mod config;
mod socks5;
mod worker;

use config::EngineConfig;
use jni::{
    objects::{JClass, JString},
    sys::{jboolean, jstring, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::{
    ptr,
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc, Mutex, OnceLock,
    },
    time::Duration,
};
use tokio::{
    net::TcpListener,
    runtime::{Builder, Runtime},
    sync::watch,
};

struct EngineRuntime {
    runtime: Runtime,
    shutdown: watch::Sender<bool>,
    listener_running: Arc<AtomicBool>,
}

// The runtime handle can outlive its listener task after a fatal accept error.
// Track the task itself so nativeIsRunning() never reports a stale engine as healthy.
struct ListenerGuard(Arc<AtomicBool>);

impl Drop for ListenerGuard {
    fn drop(&mut self) {
        self.0.store(false, Ordering::Release);
    }
}

static ENGINE: OnceLock<Mutex<Option<EngineRuntime>>> = OnceLock::new();

fn engine_slot() -> &'static Mutex<Option<EngineRuntime>> {
    ENGINE.get_or_init(|| Mutex::new(None))
}

fn start_engine(config: EngineConfig) -> Result<(), String> {
    config.validate()?;
    let mut slot = engine_slot()
        .lock()
        .map_err(|_| "Engine state lock is poisoned".to_owned())?;
    if let Some(engine) = slot.as_ref() {
        if engine.listener_running.load(Ordering::Acquire) {
            return Ok(());
        }
    }

    // A listener task may have exited while its Tokio runtime handle remained
    // stored. Retire that stale runtime before binding a replacement listener.
    if let Some(stale_engine) = slot.take() {
        let _ = stale_engine.shutdown.send(true);
        stale_engine.runtime.shutdown_timeout(Duration::from_secs(2));
    }

    let runtime = Builder::new_multi_thread()
        .worker_threads(2)
        .thread_name("velora-engine")
        .enable_all()
        .build()
        .map_err(|error| format!("Cannot create Rust runtime: {error}"))?;

    let bind_address = format!("{}:{}", config.listen_host, config.listen_port);
    let listener = runtime
        .block_on(TcpListener::bind(&bind_address))
        .map_err(|error| format!("Cannot bind local SOCKS5 listener at {bind_address}: {error}"))?;

    let actual_address = listener
        .local_addr()
        .map(|address| address.to_string())
        .unwrap_or(bind_address);
    let config = Arc::new(config);
    let (shutdown_tx, mut shutdown_rx) = watch::channel(false);

    let listener_running = Arc::new(AtomicBool::new(true));
    let task_listener_running = Arc::clone(&listener_running);
    runtime.spawn(async move {
        let _listener_guard = ListenerGuard(task_listener_running);
        loop {
            tokio::select! {
                changed = shutdown_rx.changed() => {
                    if changed.is_err() || *shutdown_rx.borrow() {
                        break;
                    }
                }
                accepted = listener.accept() => {
                    match accepted {
                        Ok((stream, _peer)) => {
                            let config = Arc::clone(&config);
                            tokio::spawn(async move {
                                if let Err(error) = socks5::handle_connection(stream, config).await {
                                    eprintln!("VELORA engine SOCKS5 session: {error:#}");
                                }
                            });
                        }
                        Err(error) => {
                            eprintln!("VELORA engine listener error: {error}");
                            break;
                        }
                    }
                }
            }
        }
    });

    *slot = Some(EngineRuntime {
        runtime,
        shutdown: shutdown_tx,
        listener_running,
    });
    eprintln!("VELORA Rust engine listening on {actual_address}");
    Ok(())
}

fn stop_engine() {
    if let Ok(mut slot) = engine_slot().lock() {
        if let Some(engine) = slot.take() {
            let _ = engine.shutdown.send(true);
            engine.runtime.shutdown_timeout(Duration::from_secs(2));
        }
    }
}

fn running() -> bool {
    engine_slot()
        .lock()
        .map(|slot| {
            slot.as_ref()
                .map(|engine| engine.listener_running.load(Ordering::Acquire))
                .unwrap_or(false)
        })
        .unwrap_or(false)
}

fn java_string(env: &mut JNIEnv, value: &str) -> jstring {
    env.new_string(value)
        .map(|value| value.into_raw())
        .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_velora_NativeEngine_nativeStart(
    mut env: JNIEnv,
    _class: JClass,
    config_json: JString,
) -> jstring {
    let config_text = match env.get_string(&config_json) {
        Ok(value) => value.to_string_lossy().into_owned(),
        Err(error) => return java_string(&mut env, &format!("Cannot read engine configuration: {error}")),
    };
    let config: EngineConfig = match serde_json::from_str(&config_text) {
        Ok(config) => config,
        Err(error) => return java_string(&mut env, &format!("Invalid engine configuration: {error}")),
    };

    match start_engine(config) {
        Ok(()) => java_string(&mut env, ""),
        Err(error) => java_string(&mut env, &error),
    }
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_velora_NativeEngine_nativeStop(
    _env: JNIEnv,
    _class: JClass,
) {
    stop_engine();
}

#[no_mangle]
pub extern "system" fn Java_org_telegram_messenger_velora_NativeEngine_nativeIsRunning(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    if running() { JNI_TRUE } else { JNI_FALSE }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_bind_only_to_loopback() {
        let config = EngineConfig::default();
        assert_eq!(config.listen_host, "127.0.0.1");
        assert_eq!(config.listen_port, 10889);
        assert!(config.validate().is_ok());
    }

    #[test]
    fn rejects_public_listener_address() {
        let mut config = EngineConfig::default();
        config.listen_host = "0.0.0.0".to_owned();
        assert!(config.validate().is_err());
    }

    #[test]
    fn worker_requires_secure_url_and_token() {
        let mut config = EngineConfig::default();
        config.worker_url = Some("https://worker.example".to_owned());
        config.worker_token = Some("example-token".to_owned());
        assert!(config.validate().is_err());
    }

    #[test]
    fn listener_guard_marks_task_inactive_when_it_exits() {
        let running = Arc::new(AtomicBool::new(true));
        {
            let _guard = ListenerGuard(Arc::clone(&running));
            assert!(running.load(Ordering::Acquire));
        }
        assert!(!running.load(Ordering::Acquire));
    }
}
