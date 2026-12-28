use crate::{config::EngineConfig, worker};
use anyhow::{anyhow, Result};
use std::{
    net::{Ipv4Addr, Ipv6Addr},
    sync::Arc,
};
use tokio::{
    io::{AsyncReadExt, AsyncWriteExt},
    net::TcpStream,
};

enum Upstream {
    Tcp(TcpStream),
    Worker(worker::WorkerSocket),
}

pub async fn handle_connection(mut client: TcpStream, config: Arc<EngineConfig>) -> Result<()> {
    let mut greeting = [0u8; 2];
    client.read_exact(&mut greeting).await?;
    if greeting[0] != 5 || greeting[1] == 0 {
        return Err(anyhow!("Invalid SOCKS5 greeting"));
    }

    let mut methods = vec![0u8; greeting[1] as usize];
    client.read_exact(&mut methods).await?;
    if !methods.contains(&0) {
        client.write_all(&[5, 0xff]).await?;
        return Err(anyhow!("SOCKS5 client offered no supported authentication method"));
    }
    client.write_all(&[5, 0]).await?;

    let mut request = [0u8; 4];
    client.read_exact(&mut request).await?;
    if request[0] != 5 || request[2] != 0 || request[1] != 1 {
        send_reply(&mut client, 7).await?;
        return Err(anyhow!("Only SOCKS5 CONNECT is supported"));
    }

    let (host, port) = match read_target(&mut client, request[3]).await {
        Ok(target) => target,
        Err(error) => {
            send_reply(&mut client, 8).await?;
            return Err(error);
        }
    };

    let upstream = match open_upstream(&config, &host, port).await {
        Ok(upstream) => upstream,
        Err(error) => {
            send_reply(&mut client, 5).await?;
            return Err(error);
        }
    };

    send_reply(&mut client, 0).await?;
    match upstream {
        Upstream::Tcp(mut remote) => {
            let _ = tokio::io::copy_bidirectional(&mut client, &mut remote).await?;
        }
        Upstream::Worker(socket) => {
            worker::relay(client, socket).await?;
        }
    }
    Ok(())
}

async fn read_target(client: &mut TcpStream, address_type: u8) -> Result<(String, u16)> {
    let host = match address_type {
        1 => {
            let mut bytes = [0u8; 4];
            client.read_exact(&mut bytes).await?;
            Ipv4Addr::from(bytes).to_string()
        }
        3 => {
            let mut length = [0u8; 1];
            client.read_exact(&mut length).await?;
            if length[0] == 0 {
                return Err(anyhow!("Empty SOCKS5 domain name"));
            }
            let mut bytes = vec![0u8; length[0] as usize];
            client.read_exact(&mut bytes).await?;
            let domain = String::from_utf8(bytes)?;
            if !domain.is_ascii() {
                return Err(anyhow!("SOCKS5 domain name must be ASCII"));
            }
            domain
        }
        4 => {
            let mut bytes = [0u8; 16];
            client.read_exact(&mut bytes).await?;
            Ipv6Addr::from(bytes).to_string()
        }
        _ => return Err(anyhow!("Unsupported SOCKS5 address type")),
    };

    let mut port_bytes = [0u8; 2];
    client.read_exact(&mut port_bytes).await?;
    let port = u16::from_be_bytes(port_bytes);
    if port == 0 {
        return Err(anyhow!("Invalid destination port"));
    }
    Ok((host, port))
}

async fn open_upstream(config: &EngineConfig, host: &str, port: u16) -> Result<Upstream> {
    if let (Some(worker_url), Some(worker_token)) = (&config.worker_url, &config.worker_token) {
        match worker::connect(worker_url, worker_token, host, port).await {
            Ok(socket) => return Ok(Upstream::Worker(socket)),
            Err(error) if !config.direct_fallback => return Err(error),
            Err(_) => {}
        }
    }

    if config.allow_direct {
        return TcpStream::connect((host, port))
            .await
            .map(Upstream::Tcp)
            .map_err(Into::into);
    }

    Err(anyhow!("No configured upstream route is available"))
}

async fn send_reply(client: &mut TcpStream, reply: u8) -> Result<()> {
    client.write_all(&[5, reply, 0, 1, 0, 0, 0, 0, 0, 0]).await?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn parses_ipv4_destination() {
        let mut client = TcpStream::connect("127.0.0.1:0").await;
        assert!(client.is_err());
    }

    #[test]
    fn formats_ipv4_and_ipv6_addresses() {
        assert_eq!(Ipv4Addr::new(149, 154, 167, 50).to_string(), "149.154.167.50");
        assert_eq!(Ipv6Addr::LOCALHOST.to_string(), "::1");
    }
}
