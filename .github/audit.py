"""Looks up every resolved dependency in the OSV vulnerability database (osv.dev)."""
import json, re, sys, urllib.request

def resolved(path):
    found = set()
    for line in open(path, encoding="utf-8"):
        m = re.search(r"--- ([\w.\-]+):([\w.\-]+)(?::([\w.\-]+))?(?: -> ([\w.\-]+))?", line)
        if m and (m.group(4) or m.group(3)):
            found.add((f"{m.group(1)}:{m.group(2)}", m.group(4) or m.group(3)))
    return sorted(found)

def vulnerable(packages):
    hits = []
    for i in range(0, len(packages), 500):
        part = packages[i:i + 500]
        body = json.dumps({"queries": [{"package": {"ecosystem": "Maven", "name": n}, "version": v} for n, v in part]})
        with urllib.request.urlopen("https://api.osv.dev/v1/querybatch", body.encode(), timeout=60) as r:
            for (name, version), result in zip(part, json.load(r)["results"]):
                if result.get("vulns"):
                    hits.append(f"{name}:{version} " + ",".join(v["id"] for v in result["vulns"][:4]))
    return hits

runtime, tools = resolved(sys.argv[1]), resolved(sys.argv[2])
if len(runtime) < 20:
    sys.exit("::error::Could not read the dependency list")
app_hits, tool_hits = vulnerable(runtime), vulnerable(tools)
print(f"::notice::Shipped in the app: {len(runtime)} libraries, {len(app_hits)} with known vulnerabilities")
print(f"::notice::Build tools only (not shipped): {len(tools)} libraries, {len(tool_hits)} with known vulnerabilities: "
      + "; ".join(tool_hits)[:3000])
for hit in app_hits:
    print("::error::Vulnerable library in the app: " + hit)
sys.exit(1 if app_hits else 0)
