# Tasks: Reliable Call Media over SOCKS5

## Audit

- [x] Trace proxy creation from VoIPService into private-call and group-call JNI constructors.
- [x] Verify reference group engine installs the SOCKS5 TCP socket factory and disables UDP/STUN.
- [x] Verify custom group engine forwards SOCKS5 settings to GroupNetworkManager and disables UDP/STUN.
- [x] Identify the stale-runtime health-reporting defect in the Rust listener lifecycle.

## Implementation

- [x] Track the actual SOCKS5 listener task state.
- [x] Mark the listener inactive when its task exits.
- [x] Replace a stale runtime before starting a new listener.
- [x] Add a Rust unit test for listener task exit state.
- [x] Correct call proxy setting labels for private and group calls.
- [x] Correct the Worker fallback comment to match the enforced no-fallback behavior.
- [x] Await the Cloudflare TCP socket's `opened` promise before acknowledging SOCKS5 CONNECT.
- [x] Prevent an enabled but unavailable local call relay from silently returning a null proxy and falling back to direct media.

## Verification

- [ ] Run Rust unit tests.
- [ ] Verify Worker syntax and exercise both successful and rejected upstream TCP opens.
- [ ] Verify the signed Android release workflow.
- [ ] Test private audio and video calls on a physical Samsung device.
- [ ] Test group audio and video calls on a physical Samsung device.
- [ ] Test both direct TCP and configured Cloudflare Worker routes.
- [ ] Confirm failures are visible in redacted logs and do not remain falsely reported as connected.
- [ ] Verify on-device that local relay startup failures do not fall back to unproxied UDP media.
