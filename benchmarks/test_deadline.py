"""Proves a stalled request cannot hang the benchmark.

The harness previously used `urlopen(timeout=...)`, which bounds a single socket operation and
not the exchange. A server that holds the connection and trickles bytes never trips it: one real
case ran for 27.881 s - 7,7 hours - against a configured 240 s limit.

This stands up a server that accepts the connection, sends headers, and then deliberately never
finishes the body. The assertion is that `ask` gives up at the deadline and reports the case as
an explicit failure instead of blocking.

USAGE
    python benchmarks/test_deadline.py
"""

from __future__ import annotations

import http.server
import sys
import threading
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from run_quality import ask  # noqa: E402


class HardStallHandler(http.server.BaseHTTPRequestHandler):
    """Promises a body and then sends nothing at all."""

    def do_POST(self) -> None:  # noqa: N802
        length = int(self.headers.get("Content-Length", 0) or 0)
        self.rfile.read(length)
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", "100000")
        self.end_headers()
        self.wfile.write(b'{"answer": "')
        self.wfile.flush()
        time.sleep(120)

    def log_message(self, *args) -> None:  # noqa: D102
        return


class TrickleHandler(http.server.BaseHTTPRequestHandler):
    """Sends a byte at a time, forever - the case that actually caused the 7,7-hour request.

    This is the dangerous shape and the reason a socket timeout is not enough: every individual
    read succeeds, so the read timer is reset again and again and never expires. Only a deadline
    over the whole exchange can end it.
    """

    def do_POST(self) -> None:  # noqa: N802
        length = int(self.headers.get("Content-Length", 0) or 0)
        self.rfile.read(length)
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", "100000")
        self.end_headers()
        try:
            for _ in range(100_000):
                self.wfile.write(b" ")
                self.wfile.flush()
                time.sleep(0.5)
        except Exception:  # noqa: BLE001
            return

    def log_message(self, *args) -> None:  # noqa: D102
        return


class ThreadedStallServer(http.server.ThreadingHTTPServer):
    """Handler threads must not outlive the test.

    With the default server a handler still writing bytes keeps the interpreter alive after the
    assertions pass, so the test hangs at teardown rather than failing - which is indistinguishable
    from the bug it is testing for.
    """

    daemon_threads = True
    allow_reuse_address = True


def probe(handler, deadline: int) -> tuple[float, object, int, str | None]:
    server = ThreadedStallServer(("127.0.0.1", 0), handler)
    port = server.server_address[1]
    threading.Thread(target=server.serve_forever, daemon=True).start()
    started = time.perf_counter()
    body, _elapsed_ms, status, error = ask(
        f"http://127.0.0.1:{port}", "token-irrelevante", "pregunta", deadline)
    waited = time.perf_counter() - started
    server.shutdown()
    return waited, body, status, error


def main() -> int:
    deadline = 6
    failures: list[str] = []

    # 1. A hard stall. The socket read timeout is the tighter of the two limits, so it fires
    #    first - and reporting a read timeout is the more precise diagnosis. What the contract
    #    requires is that the wait is BOUNDED and the case fails explicitly, not which of the
    #    two limits caught it.
    waited, body, status, error = probe(HardStallHandler, deadline)
    print(f"[parada seca]  espera={waited:.1f}s  body={body}  status={status}  error={error}")
    if waited > deadline + 4:
        failures.append(f"parada seca: espera {waited:.1f}s por encima del plazo {deadline}s")
    if body is not None or error is None:
        failures.append("parada seca: debe fallar explicitamente y sin cuerpo")

    # 2. A slow trickle. Each read succeeds, so the read timeout never expires; this is the shape
    #    that produced a 27.881 s request against a 240 s limit. Only the total deadline ends it,
    #    and it must be reported as such.
    waited, body, status, error = probe(TrickleHandler, deadline)
    print(f"[goteo lento]  espera={waited:.1f}s  body={body}  status={status}  error={error}")
    if waited > deadline + 4:
        failures.append(f"goteo: espera {waited:.1f}s por encima del plazo {deadline}s")
    if body is not None:
        failures.append("goteo: no debe devolver cuerpo al agotar el plazo")
    if not error or "DEADLINE_EXCEEDED" not in error:
        failures.append(f"goteo: debe reportarse DEADLINE_EXCEEDED, no {error!r}")
    if status != 0:
        failures.append(f"goteo: status debe ser 0, no {status}")

    if failures:
        for f in failures:
            print(f"  FALLO: {f}")
        return 1
    print("\nOK: ni una parada seca ni un goteo lento pueden detener el benchmark; "
          "ambos se registran como fallo explicito")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
