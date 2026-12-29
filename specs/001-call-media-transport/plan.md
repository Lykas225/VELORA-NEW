# Implementation Plan: Reliable Call Media over SOCKS5

## Context

The Java call service passes a loopback SOCKS5 proxy to the private-call and group-call native engines. The reference group engine installs a SOCKS5 socket factory in the ICE port allocator and disables UDP/STUN while proxied. The custom group engine passes the proxy host and port to GroupNetworkManager, which applies the same TCP-only policy.

The Rust engine previously reported running when its global slot contained an EngineRuntime. That slot could remain populated after the detached listener task had exited on a fatal accept error.

## Implementation

1. Track listener-task liveness with an AtomicBool owned by EngineRuntime.
2. Use an RAII guard to clear the liveness flag whenever the listener task exits.
3. Make nativeIsRunning report the listener flag rather than slot presence.
4. Retire a stale runtime before starting a replacement listener.
5. Add a Rust unit test for listener-task exit state.
6. Correct UI labels and comments so they describe the call proxy and Worker fallback behavior accurately.
7. Await Cloudflare `socket.opened` before sending the Worker's successful tunnel acknowledgement.
8. Make enabled call proxy routing fail closed when the local listener cannot start, preventing a null descriptor from silently enabling direct P2P/UDP.

## Constraints

- Stay on the existing master branch.
- Do not weaken Telegram signaling or DTLS/SRTP security.
- Do not add a direct fallback when a Worker is configured.
- Do not change ICE destination allowlists or ports without observed endpoint evidence.

## Verification

- Run Rust unit tests with `cargo test --manifest-path TMessagesProj/jni/velora-engine/Cargo.toml`.
- Verify Worker syntax and confirm upstream-open failures return a negative acknowledgement before SOCKS5 success.
- Run the existing Android release workflow.
- On a physical Samsung device, test private audio, private video, group audio, and group video with the Worker enabled and disabled.
- Capture redacted VoIP/Rust relay logs for any remaining connecting state.

## Risks

- This change fixes stale listener health and restart behavior; it may not be the only cause of an individual call failure.
- Fail-closed startup behavior preserves the selected route but will cause a call to fail until the local relay starts; the user must be shown the underlying error through logs/support diagnostics.
- CI success proves compilation/packaging, not media connectivity.
