use anyhow::{anyhow, Context, Result};
use futures_util::{SinkExt, StreamExt};
use serde::Deserialize;
use serde_json::json;
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
    time::{timeout, Duration},
};
use tokio_tungstenite::{
    connect_async,
    tungstenite::Message,
    MaybeTlsStream, WebSocketStream,
};

pub type WorkerSocket = WebSocketStream<MaybeTlsStream<TcpStream>>;

#[derive(Deserialize)]
struct ConnectAck {
    ok: bool,
    #[serde(default)]
    error: Option<String>,
}

pub async fn connect(
    worker_url: &str,
    token: &str,
    host: &str,
    port: u16,
) -> Result<WorkerSocket> {
    if port != 443 {
        return Err(anyhow!("Cloudflare Worker relay is restricted to TCP port 443"));
    }

    let (mut socket, _) = timeout(Duration::from_secs(12), connect_async(worker_url))
        .await
        .context("Cloudflare Worker connection timed out")??
        ;
    let request = json!({
        "op": "connect",
        "host": host,
        "port": port,
        "token": token,
        "protocol": 1
    });
    socket.send(Message::Text(request.to_string().into())).await?;

    let response = timeout(Duration::from_secs(10), socket.next())
        .await
        .context("Cloudflare Worker did not acknowledge the tunnel")?
        .ok_or_else(|| anyhow!("Cloudflare Worker closed before acknowledging the tunnel"))??;

    match response {
        Message::Text(text) => {
            let ack: ConnectAck = serde_json::from_str(text.as_ref())
                .context("Invalid Cloudflare Worker acknowledgement")?;
            if !ack.ok {
                return Err(anyhow!(
                    "Cloudflare Worker rejected the tunnel: {}",
                    ack.error.unwrap_or_else(|| "unspecified error".to_owned())
                ));
            }
            Ok(socket)
        }
        _ => Err(anyhow!("Cloudflare Worker returned an unexpected handshake frame")),
    }
}

pub async fn relay(mut tcp: TcpStream, socket: WorkerSocket) -> Result<()> {
    let (mut ws_write, mut ws_read) = socket.split();
    let (mut tcp_read, mut tcp_write) = tcp.into_split();

    let tcp_to_ws = async {
        let mut buffer = [0u8; 16 * 1024];
        loop {
            let count = tcp_read.read(&mut buffer).await?;
            if count == 0 {
                break;
            }
            ws_write
                .send(Message::Binary(buffer[..count].to_vec().into()))
                .await?;
        }
        let _ = ws_write.send(Message::Close(None)).await;
        Ok::<(), anyhow::Error>(())
    };

    let ws_to_tcp = async {
        while let Some(frame) = ws_read.next().await {
            match frame? {
                Message::Binary(bytes) => tcp_write.write_all(&bytes).await?,
                Message::Close(_) => break,
                Message::Ping(_) | Message::Pong(_) => {}
                Message::Text(_) => {}
                _ => {}
            }
        }
        Ok::<(), anyhow::Error>(())
    };

    tokio::select! {
        result = tcp_to_ws => result,
        result = ws_to_tcp => result,
    }
}
