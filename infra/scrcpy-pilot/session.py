"""Internal lifecycle service for the single configured support device."""
import signal
import socket
import subprocess
from http.server import BaseHTTPRequestHandler, HTTPServer


class Controller(BaseHTTPRequestHandler):
    process = None

    def respond(self, status):
        self.send_response(status)
        self.send_header("Content-Length", "0")
        self.end_headers()

    def do_GET(self):
        if self.path != "/status":
            return self.respond(404)
        child = Controller.process
        if child is None or child.poll() is not None:
            return self.respond(410)
        try:
            with socket.create_connection(("127.0.0.1", 6080), timeout=0.2):
                pass
        except OSError:
            return self.respond(202)
        self.respond(200)

    def do_POST(self):
        if self.path == "/stop":
            stop()
        elif self.path == "/start":
            child = Controller.process
            if child is not None and child.poll() is None:
                return self.respond(409)
            Controller.process = subprocess.Popen(["/usr/local/bin/run-scrcpy-pilot", "--dashboard"])
        else:
            return self.respond(404)
        self.respond(204)


def stop():
    child = Controller.process
    if child is not None and child.poll() is None:
        child.terminate()
        try:
            child.wait(timeout=6)
        except subprocess.TimeoutExpired:
            child.kill()
            child.wait(timeout=2)
    Controller.process = None


def terminate(_signal, _frame):
    raise SystemExit


signal.signal(signal.SIGTERM, terminate)
try:
    with HTTPServer(("0.0.0.0", 6081), Controller) as server:
        server.serve_forever()
finally:
    stop()
