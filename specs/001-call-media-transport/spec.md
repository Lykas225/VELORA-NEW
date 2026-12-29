# Feature Specification: Reliable Call Media over SOCKS5

**Feature ID:** 001-call-media-transport  
**Status:** In progress  
**Owner branch:** master

## Problem

A call can complete Telegram signaling and still remain in a connecting state when the media path cannot establish its ICE/TCP transport. VELORA supports an optional loopback SOCKS5 relay for private and group call media. The relay's health indicator must describe the listener task itself, not merely the existence of a Tokio runtime handle.

## User story

As a VELORA user, I want private and group audio/video calls to use the configured TCP relay reliably, and I want a failed relay to be detected rather than treated as healthy.

## Functional requirements

- **FR-001 — Call coverage:** When the TCP call proxy is enabled, both private and group call engines receive the loopback SOCKS5 endpoint.
- **FR-002 — Live health:** The native engine reports running only while its SOCKS5 listener task is alive.
- **FR-003 — Stale recovery:** If the listener task exits, a later start request retires the stale Tokio runtime and binds a fresh listener.
- **FR-004 — Explicit Worker routing:** When a Cloudflare Worker is configured, direct fallback remains disabled. A rejected Worker tunnel must not silently bypass the selected route.
- **FR-005 — Transport safety:** SOCKS5 call media continues to use TCP; UDP/STUN are not sent through a SOCKS5 TCP tunnel. Telegram signaling and media encryption remain unchanged.
- **FR-006 — Honest UI:** Settings must describe the call proxy as applying to private and group calls.
- **FR-007 — Confirmed upstream:** The Worker sends a positive SOCKS5 CONNECT acknowledgement only after Cloudflare's outbound TCP socket reports `opened`. A destination connection failure must be returned as an error, not acknowledged as a successful tunnel.
- **FR-008 — Fail-closed call routing:** If call proxying is enabled but the local SOCKS5 listener cannot start, private and group call creation must not silently fall back to unproxied P2P/UDP.

## Acceptance criteria

1. A listener task that exits changes the engine health result to false.
2. Starting an engine with a stale runtime handle replaces that runtime and starts a fresh listener.
3. The Rust unit test for listener lifecycle passes.
4. The enabled route remains loopback-only and Worker failures do not trigger direct fallback when a Worker is configured.
5. The call proxy setting text identifies both private and group calls.
6. CI builds the signed Android release. This is build verification only; it does not replace real-device call testing.
7. The Worker sends `ok: true` only after `socket.opened` resolves; a rejected upstream connection never receives a successful SOCKS5 reply.
8. With call proxying enabled, a local relay startup failure never produces a null proxy descriptor; the media engine remains on the configured loopback TCP path and does not silently select unproxied UDP.

## Out of scope

- Changing Telegram signaling, call negotiation, DTLS/SRTP, or codec behavior.
- Broadening Cloudflare Worker destination allowlists or supported TCP ports without observed ICE endpoint data.
- Claiming a call is fixed without testing private and group audio/video on a physical Samsung device and a configured Worker.

## Known verification limit

The source audit confirms that both group-call engines wire SOCKS5 into their TCP socket factories and disable UDP/STUN when a proxy is supplied. The actual user-reported connecting failure still requires on-device logs and a real Worker/network test to identify any remaining endpoint-specific cause.
