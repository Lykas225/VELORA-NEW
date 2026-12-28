use serde::Deserialize;
use url::Url;

#[derive(Clone, Debug, Deserialize)]
#[serde(default)]
pub struct EngineConfig {
    pub listen_host: String,
    pub listen_port: u16,
    pub worker_url: Option<String>,
    pub worker_token: Option<String>,
    pub allow_direct: bool,
    pub direct_fallback: bool,
}

impl Default for EngineConfig {
    fn default() -> Self {
        Self {
            listen_host: "127.0.0.1".to_owned(),
            listen_port: 10889,
            worker_url: None,
            worker_token: None,
            allow_direct: true,
            direct_fallback: false,
        }
    }
}

impl EngineConfig {
    pub fn validate(&self) -> Result<(), String> {
        if self.listen_host != "127.0.0.1" && self.listen_host != "::1" && self.listen_host != "localhost" {
            return Err("The local SOCKS5 listener must bind to loopback only".to_owned());
        }
        if self.listen_port == 0 {
            return Err("The SOCKS5 listen port must be between 1 and 65535".to_owned());
        }

        match (&self.worker_url, &self.worker_token) {
            (Some(worker_url), Some(token)) => {
                let parsed = Url::parse(worker_url).map_err(|_| "Invalid Cloudflare Worker URL".to_owned())?;
                if parsed.scheme() != "wss" || parsed.host_str().is_none() {
                    return Err("Cloudflare Worker transport requires a valid wss:// URL".to_owned());
                }
                if token.trim().is_empty() {
                    return Err("Cloudflare Worker token is empty".to_owned());
                }
            }
            (Some(_), None) => return Err("Cloudflare Worker token is required when a Worker URL is configured".to_owned()),
            (None, Some(_)) => return Err("Cloudflare Worker URL is required when a Worker token is configured".to_owned()),
            (None, None) if !self.allow_direct => {
                return Err("No upstream is configured and direct connections are disabled".to_owned())
            }
            _ => {}
        }

        Ok(())
    }
}
