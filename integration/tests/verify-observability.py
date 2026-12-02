"""Scénario sur la pile Compose locale, à lancer depuis la racine."""
import json
import subprocess
import time
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from uuid import uuid4


JAEGER = "http://localhost:16686"
PARENT = "0123456789abcdef"
BRIDGES = {
    "rail": ("http://localhost:8082/v1", "Casablanca", "Rabat", "corba"),
    "air": ("http://localhost:8083/v1", "Rabat", "Paris", "soap"),
}


def compose(*args):
    return subprocess.check_output(["docker", "compose", *args], text=True)


def search_path(name):
    _, origin, destination, _ = BRIDGES[name]
    return f"/offers?origin={origin}&destination={destination}&date=2026-11-15"


def request(name, path, status=200, key=None, body=None):
    trace_id = uuid4().hex
    headers = {"traceparent": f"00-{trace_id}-{PARENT}-01"}
    if key:
        headers["Idempotency-Key"] = key
    if body:
        headers["Content-Type"] = "application/json"
    req = Request(BRIDGES[name][0] + path, headers=headers,
                  data=json.dumps(body).encode() if body else None,
                  method="GET" if path.startswith("/offers?") else "POST")
    try:
        response = urlopen(req, timeout=30)
    except HTTPError as error:
        response = error
    with response:
        data = response.read()
        assert response.status == status, (name, path, response.status, data)
        return trace_id, json.loads(data) if data else None


def tags(span):
    return {tag["key"]: tag["value"] for tag in span["tags"]}


def inspect_trace(name, trace_id, operation, jdbc=False, failed=False, secret=None):
    # Le serveur termine sa requête après ses enfants. Attendre aussi les lots OTLP.
    deadline = time.monotonic() + 40
    while True:
        try:
            with urlopen(f"{JAEGER}/api/traces/{trace_id}", timeout=5) as response:
                trace = json.load(response)["data"][0]
            spans = trace["spans"]
            server, = [s for s in spans if tags(s).get("span.kind") == "server"]
            break
        except (URLError, IndexError, ValueError, TypeError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(1)
    assert all(s["traceID"] == trace_id for s in spans)
    assert trace["processes"][server["processID"]]["serviceName"] == name + "-bridge"
    assert any(r["spanID"] == PARENT for r in server["references"])
    if secret:
        assert secret not in json.dumps(trace)
    if jdbc:
        assert any(tags(s).get("db.system.name", tags(s).get("db.system")) == "h2" for s in spans)
    manual = [s for s in spans if s["operationName"].startswith(("corba.", "soap."))]
    if operation:
        client, = manual
        assert client["operationName"] == operation and tags(client)["span.kind"] == "client"
        by_id = {s["spanID"]: s for s in spans}

        def descendant(span, ancestor):
            while span["references"]:
                parent = span["references"][0]["spanID"]
                if parent == ancestor["spanID"]:
                    return True
                if parent not in by_id:
                    break
                span = by_id[parent]
            return False

        assert descendant(client, server)
        if name == "air" and not failed:
            assert any(tags(s).get("span.kind") == "client" and
                       ("http.request.method" in tags(s) or "http.method" in tags(s)) and
                       descendant(s, client) for s in spans)
        if failed:
            assert tags(client).get("error") or tags(client).get("otel.status_code") == "ERROR"
            assert any(any(f["key"] == "exception.type" for f in e["fields"]) for e in client["logs"])
        log = compose("logs", "--no-color", name + "-bridge")
        line = next(line for line in log.splitlines()
                    if f"trace_id={trace_id} span_id={client['spanID']}" in line)
        print(line, flush=True)
    else:
        assert not manual, manual
    print(trace_id, [(s["operationName"], s["spanID"], [r["spanID"] for r in s["references"]])
                     for s in spans], flush=True)


def scenario(name):
    _, _, _, protocol = BRIDGES[name]
    ops = ["search", "hold", "confirm", "cancel"] if name == "rail" else [
        "searchFlights", "holdFlight", "confirmFlight", "cancelFlight"]
    search, hold, confirm, cancel = [protocol + "." + op for op in ops]
    path = search_path(name)
    trace_id, offers = request(name, path)
    checks = [(trace_id, search)]
    offer = next(o for o in offers if o["available"] > 0)
    key = uuid4().hex
    body = {"quantity": 1, "offerId": offer["offerId"]}
    trace_id, held = request(name, "/holds", key=key, body=body)
    ref = held["holdId"]
    try:
        checks.append((trace_id, hold, True, False, key))
        trace_id, replay = request(name, "/holds", key=key, body=body)
        assert replay == held
        checks.append((trace_id, None, True, False, key))
        confirm_path = f"/holds/{ref}/confirm"
        trace_id, booking = request(name, confirm_path)
        ref = booking["bookingRef"]
        checks.append((trace_id, confirm, True))
        trace_id, replay = request(name, confirm_path)
        assert replay == booking
        checks.append((trace_id, None, True))
    finally:
        trace_id, _ = request(name, f"/bookings/{ref}/cancel", 204)
        checks.append((trace_id, cancel))
    body["quantity"] = offer["available"] + 1
    trace_id, err = request(name, "/holds", 409, uuid4().hex, body)
    assert err["code"] == "NOT_AVAILABLE"
    checks.append((trace_id, hold, True, True))
    compose("pause", name)
    try:
        trace_id, err = request(name, path, 503)
        assert err["code"] == "PROVIDER_UNAVAILABLE"
        checks.append((trace_id, search, False, True))
    finally:
        compose("unpause", name)
    for check in checks:
        inspect_trace(name, *check)


if __name__ == "__main__":
    with urlopen(JAEGER, timeout=5) as ui:
        assert ui.status == 200
    # Suspendre le collecteur conserve les traces déjà présentes en mémoire.
    compose("pause", "jaeger")
    try:
        for bridge in BRIDGES:
            request(bridge, search_path(bridge))
            print(bridge, "HTTP 200 avec Jaeger suspendu", flush=True)
    finally:
        compose("unpause", "jaeger")
    for bridge in BRIDGES:
        scenario(bridge)
