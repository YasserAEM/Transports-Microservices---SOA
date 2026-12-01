"""Run from the repository root against the local Compose stack (Python 3)."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager
import json
import subprocess
from time import monotonic, sleep
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from uuid import uuid4


def compose(*args):
    subprocess.run(["docker", "compose", *args], check=True)


def scenario(name, test_outage):
    port, origin, dest = {"rail": (8082, "Casablanca", "Rabat"),
                          "air": (8083, "Rabat", "Paris")}[name]
    base = f"http://localhost:{port}/v1"
    query = urlencode(dict(origin=origin, destination=dest, date="2026-11-15"))

    def http(method, path, key=None, body=None):
        headers = {"Content-Type": "application/json"}
        if key:
            headers["Idempotency-Key"] = key
        data = json.dumps(body).encode() if body is not None else None
        request = Request(base + path, data=data, headers=headers, method=method)
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None

    def offers():
        status, body = http("GET", "/offers?" + query)
        assert status == 200, (status, body)
        return body

    def ready():
        end = monotonic() + 90
        while True:
            try:
                return offers()
            except (AssertionError, URLError, ConnectionError):
                if monotonic() >= end:
                    raise
                sleep(1)

    offer = next(o for o in ready() if o["available"] > 0)
    initial, offer_id = offer["available"], offer["offerId"]

    def stock(expected):
        actual = next(o["available"] for o in offers() if o["offerId"] == offer_id)
        assert actual == expected, (actual, expected)
        return actual

    def hold(key, qty=1):
        return http("POST", "/holds", key, {"quantity": qty, "offerId": offer_id})

    def cancel(ref):
        assert http("POST", f"/bookings/{ref}/cancel") == (204, None)

    @contextmanager
    def cleanup():
        references = set()
        try:
            yield references
        finally:
            for ref in references:
                cancel(ref)

    key = str(uuid4())
    with cleanup() as refs:
        status, body = hold(key)
        assert status == 200, body
        ref = body["holdId"]
        refs.add(ref)
        assert hold(key) == (200, body)
        remaining = stock(initial - 1)
        status, err = hold(key, 2)
        assert (status, err["code"]) == (409, "IDEMPOTENCY_CONFLICT")
        compose("up", "-d", "--no-deps", "--force-recreate", name + "-bridge")
        ready()
        assert hold(key) == (200, body)
        path = f"/holds/{ref}/confirm"
        status, booking = http("POST", path)
        assert status == 200, booking
        booked = booking["bookingRef"]
        refs.add(booked)
        assert http("POST", path, str(uuid4())) == (200, booking)
        cancel(booked)
        cancel(booked)
        assert hold(key) == (200, body)
        print(name, offer_id, ref, booked, "stock", initial, remaining, stock(initial), flush=True)

    key = str(uuid4())
    with cleanup() as refs, ThreadPoolExecutor(8) as workers:
        results = list(workers.map(hold, [key] * 8))
        refs.update(body["holdId"] for status, body in results if status == 200)
        assert len(refs) == 1, results
        assert all(status == 200 or (status, body["code"]) == (409, "REQUEST_IN_PROGRESS")
                   for status, body in results), results
        stock(initial - 1)
        ref = next(iter(refs))
        cancel(ref)
        cancel(ref)
        print(name, "concurrent", [s for s, _ in results], "stock", stock(initial), flush=True)

    with cleanup() as refs, ThreadPoolExecutor(8) as workers:
        status, body = hold(str(uuid4()))
        assert status == 200, body
        ref = body["holdId"]
        refs.add(ref)

        def confirm(_):
            return http("POST", f"/holds/{ref}/confirm", str(uuid4()))

        results = list(workers.map(confirm, range(8)))
        bookings = {body["bookingRef"] for status, body in results if status == 200}
        refs.update(bookings)
        assert len(bookings) == 1, results
        assert all(status == 200 or (status, body["code"]) == (409, "REQUEST_IN_PROGRESS")
                   for status, body in results), results
        stock(initial - 1)
        cancel(next(iter(bookings)))
        print(name, "concurrent confirm", [s for s, _ in results], "stock", stock(initial), flush=True)

    refused_key = str(uuid4())
    for _ in range(2):
        status, error = hold(refused_key, initial + 1)
        assert (status, error["code"]) == (409, "NOT_AVAILABLE"), (status, error)
    stock(initial)

    if test_outage:
        unknown_hold = f"/holds/test-{uuid4()}/confirm"
        compose("pause", name)
        try:
            status, body = http("POST", f"/bookings/{uuid4()}/cancel")
            assert (status, body["code"]) == (503, "PROVIDER_UNAVAILABLE"), (status, body)
            print(name, "cancel during outage", status, body["code"], flush=True)
            status, body = http("POST", unknown_hold)
            assert (status, body["code"]) == (503, "OUTCOME_UNCERTAIN"), (status, body)
        finally:
            compose("unpause", name)
        ready()
        status, body = http("POST", unknown_hold)
        assert (status, body["code"]) == (503, "OUTCOME_UNCERTAIN"), (status, body)
        print(name, "confirmation after recovery", status, body["code"], flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bridge", choices=["rail", "air"])
    parser.add_argument("--outage", action="store_true", help="briefly pause and resume the partner")
    args = parser.parse_args()
    scenario(args.bridge, args.outage)
