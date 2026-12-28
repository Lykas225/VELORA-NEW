# VELORA Rust Engine

This is VELORA's independently implemented native networking engine. It does not import or link the MirrlyGram binary.

## Current implementation slice

- A loopback-only SOCKS5 CONNECT listener (default `127.0.0.1:10889`).
- Direct TCP forwarding when no Worker is configured.
- Optional Cloudflare Worker WSS TCP relay, authenticated with a per-Worker token.
- Worker relay is restricted to Telegram web domains / Telegram DC address ranges on TCP port 443.
- A JNI lifecycle API in `org.telegram.messenger.velora.NativeEngine`.

MTProto FakeTLS and the Telegram transport integration are intentionally separate follow-up modules. The existing VELORA `tg-ws-proxy-rs` bridge remains untouched until the new engine has an independently verified MTProto implementation.

## Build

From the repository root, run `./tools/build-velora-engine.sh`. The output is placed in `TMessagesProj_App/src/main/jniLibs` for the Android APK packaging step.

## Worker deployment

Deploy `cloudflare/worker.js` as a Cloudflare Worker and configure a random secret as the Worker environment variable `VELORA_WORKER_TOKEN`. Use the Worker WSS URL and the same token in the VELORA engine configuration. Do not commit the token to the repository.

The Worker is not an unrestricted public TCP relay: its code validates the token and only permits Telegram destinations on port 443.
