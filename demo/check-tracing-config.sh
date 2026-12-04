#!/usr/bin/env bash
# Vérifie sans démarrer Docker que chaque service du compose est tracé : agent OpenTelemetry dans son Dockerfile,
# configuration partagée `<<: *otel` et OTEL_SERVICE_NAME unique, égal au nom du service.
# Usage : bash demo/check-tracing-config.sh   (depuis la racine du dépôt)
set -u
python - <<'PY'
import re, sys, pathlib

compose = pathlib.Path("docker-compose.yml").read_text(encoding="utf-8").splitlines()
services = {}      # nom -> {"otel": bool, "name": str|None, "dockerfile": str|None}
current = None
in_services = False
for line in compose:
    if re.match(r"^services:\s*$", line):
        in_services = True
        continue
    if re.match(r"^\S", line) and not line.startswith("services:"):
        in_services = False
    if not in_services:
        continue
    m = re.match(r"^  ([A-Za-z0-9_-]+):\s*$", line)
    if m:
        current = m.group(1)
        services[current] = {"otel": False, "name": None, "dockerfile": None}
        continue
    if current is None:
        continue
    if re.search(r"<<:\s*\*otel", line):
        services[current]["otel"] = True
    m = re.match(r"^\s+OTEL_SERVICE_NAME:\s*(\S+)", line)
    if m:
        services[current]["name"] = m.group(1)
    m = re.match(r"^\s+dockerfile:\s*(\S+)", line)
    if m:
        services[current]["dockerfile"] = m.group(1)

problems = []
seen = {}
for name, info in services.items():
    if not info["otel"] and info["name"] is None:
        print(f"  --    {name} : pas de traçage (partenaire ou infrastructure)")
        continue
    ok = True
    if info["name"] != name:
        problems.append(f"{name} : OTEL_SERVICE_NAME vaut {info['name']!r}, attendu {name!r}")
        ok = False
    if not info["otel"]:
        problems.append(f"{name} : <<: *otel manquant")
        ok = False
    if info["name"] in seen:
        problems.append(f"{name} : OTEL_SERVICE_NAME déjà utilisé par {seen[info['name']]}")
        ok = False
    seen[info["name"]] = name
    df = info["dockerfile"]
    if df is None or not pathlib.Path(df).exists():
        problems.append(f"{name} : Dockerfile introuvable ({df})")
        ok = False
    elif "-javaagent:/app/opentelemetry-javaagent.jar" not in pathlib.Path(df).read_text(encoding="utf-8"):
        problems.append(f"{name} : {df} ne lance pas l'agent OpenTelemetry")
        ok = False
    print(f"  {'OK   ' if ok else 'ECHEC'} {name}")

print()
if problems:
    print("TRACAGE : problèmes")
    for p in problems:
        print("  - " + p)
    sys.exit(1)
print(f"TRACAGE OK : {len(seen)} services tracés, noms distincts")
PY
