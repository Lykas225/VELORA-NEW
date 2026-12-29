import { connect } from "cloudflare:sockets";

function constantTimeEqual(left, right) {
  if (typeof left !== "string" || typeof right !== "string" || left.length !== right.length) {
    return false;
  }
  let difference = 0;
  for (let index = 0; index < left.length; index += 1) {
    difference |= left.charCodeAt(index) ^ right.charCodeAt(index);
  }
  return difference === 0;
}

function allowedTelegramTarget(host, port) {
  if (port !== 443) return false;
  const value = String(host).toLowerCase();
  if (value === "web.telegram.org" || value.endsWith(".web.telegram.org")) return true;
  return /^(149\.154|91\.108)\.(\d{1,3})\.(\d{1,3})$/.test(value);
}

export default {
  async fetch(request, env, ctx) {
    if (request.headers.get("Upgrade")?.toLowerCase() !== "websocket") {
      return new Response("VELORA Worker relay", { status: 200 });
    }
    if (!env.VELORA_WORKER_TOKEN) {
      return new Response("Worker token is not configured", { status: 503 });
    }

    const pair = new WebSocketPair();
    const client = pair[0];
    const server = pair[1];
    server.accept();
    server.binaryType = "arraybuffer";

    let socket = null;
    let reader = null;
    let writer = null;
    let closed = false;
    let writeQueue = Promise.resolve();

    const closeTunnel = async () => {
      if (closed) return;
      closed = true;
      try { await writer?.close(); } catch (_) {}
      try { await reader?.cancel(); } catch (_) {}
      try { socket?.close(); } catch (_) {}
      try { server.close(); } catch (_) {}
    };

    server.addEventListener("message", (event) => {
      writeQueue = writeQueue.then(async () => {
        if (!socket) {
          if (typeof event.data !== "string") throw new Error("Expected JSON tunnel request");
          const payload = JSON.parse(event.data);
          if (payload.op !== "connect" || payload.protocol !== 1) throw new Error("Unsupported tunnel request");
          if (!constantTimeEqual(payload.token, env.VELORA_WORKER_TOKEN)) throw new Error("Unauthorized");
          if (!allowedTelegramTarget(payload.host, Number(payload.port))) throw new Error("Target is not allowed");

          socket = connect(
            { hostname: payload.host, port: Number(payload.port) },
            { allowHalfOpen: true, secureTransport: "off" }
          );
          // Do not report SOCKS5 CONNECT success until the upstream TCP socket
          // has actually opened. socket.opened rejects if the destination fails.
          await socket.opened;
          if (closed) return;
          writer = socket.writable.getWriter();
          reader = socket.readable.getReader();
          server.send(JSON.stringify({ ok: true }));

          const socketPump = (async () => {
            try {
              while (!closed) {
                const { value, done } = await reader.read();
                if (done) break;
                if (value?.byteLength) server.send(value);
              }
            } catch (_) {
              // The close path below owns cleanup.
            } finally {
              await closeTunnel();
            }
          })();
          ctx.waitUntil(socketPump);
          return;
        }

        if (event.data instanceof ArrayBuffer) {
          await writer.write(new Uint8Array(event.data));
        } else if (ArrayBuffer.isView(event.data)) {
          await writer.write(new Uint8Array(event.data.buffer, event.data.byteOffset, event.data.byteLength));
        } else {
          throw new Error("Only binary tunnel frames are accepted after setup");
        }
      }).catch((error) => {
        try { server.send(JSON.stringify({ ok: false, error: String(error.message || error) })); } catch (_) {}
        closeTunnel();
      });
    });

    server.addEventListener("close", closeTunnel);
    server.addEventListener("error", closeTunnel);

    return new Response(null, { status: 101, webSocket: client });
  }
};
