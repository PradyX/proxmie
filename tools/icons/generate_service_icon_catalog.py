#!/usr/bin/env python3
"""Build the bundled service-icon catalog from dashboardicons.com.

Service links can show a real service icon instead of a letter monogram. The
catalog is generated from the dashboard-icons project (the collection behind
dashboardicons.com) and checked into the app as `assets/service_icons.json`,
so icon search happens entirely on the device: typing a service name never
contacts a server, and only the icon the user picks is downloaded later.

The same pinned revision is used for the catalog and for the CDN URLs the app
builds at runtime (`cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons@<ref>`), so
a stored icon always resolves to the file the catalog promised.

Usage:
    python3 tools/icons/generate_service_icon_catalog.py

Only icons that exist as PNG are indexed. A handful of entries ship SVG only;
they are skipped so the app renders every icon through the same code path.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import tempfile
import urllib.request

REPO = "homarr-labs/dashboard-icons"
API = f"https://api.github.com/repos/{REPO}"
RAW = f"https://raw.githubusercontent.com/{REPO}"

# Longest alias we keep as a search key, and the most we keep per icon.
MAX_ALIAS = 40
MAX_ALIASES = 3


def fetch(url: str, cache: str, name: str) -> bytes:
    path = os.path.join(cache, name)
    if os.path.exists(path):
        with open(path, "rb") as handle:
            return handle.read()
    with urllib.request.urlopen(url, timeout=60) as response:
        data = response.read()
    with open(path, "wb") as handle:
        handle.write(data)
    return data


def resolve_ref(cache: str, ref: str) -> str:
    if ref != "main" and len(ref) == 40:
        return ref
    raw = fetch(f"{API}/commits/{ref}", cache, f"commit-{ref}.json")
    return json.loads(raw)["sha"]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ref", default="main", help="branch or commit to pin")
    parser.add_argument(
        "--out",
        default=os.path.join("assets", "service_icons.json"),
        help="asset to write",
    )
    parser.add_argument("--cache-dir", default="")
    args = parser.parse_args()

    cache = args.cache_dir or os.path.join(
        tempfile.gettempdir(), "proxmie-icon-catalog"
    )
    os.makedirs(cache, exist_ok=True)

    sha = resolve_ref(cache, args.ref)
    metadata = json.loads(fetch(f"{RAW}/{sha}/metadata.json", cache, f"meta-{sha}.json"))
    tree = json.loads(
        fetch(
            f"{API}/git/trees/{sha}?recursive=1",
            cache,
            f"tree-{sha}.json",
        )
    )
    if tree.get("truncated"):
        print("GitHub truncated the file tree; refusing to build.", file=sys.stderr)
        return 1
    pngs = {
        entry["path"][len("png/") : -len(".png")]
        for entry in tree["tree"]
        if entry["type"] == "blob"
        and entry["path"].startswith("png/")
        and entry["path"].endswith(".png")
    }

    icons = []
    skipped = []
    for slug in sorted(metadata):
        if slug not in pngs:
            skipped.append(slug)
            continue
        raw_aliases = metadata[slug].get("aliases") or []
        aliases = []
        for alias in raw_aliases:
            if not isinstance(alias, str):
                continue
            clean = " ".join(alias.split())[:MAX_ALIAS].strip()
            if clean and clean.lower().replace("-", " ") != slug.replace("-", " "):
                aliases.append(clean)
            if len(aliases) == MAX_ALIASES:
                break
        colors = metadata[slug].get("colors") or {}
        dark = colors.get("dark")
        light = colors.get("light")
        icon = {"s": slug}
        if aliases:
            icon["a"] = aliases
        if isinstance(dark, str) and dark in pngs and dark != slug:
            icon["d"] = dark
        if isinstance(light, str) and light in pngs and light != slug:
            icon["l"] = light
        icons.append(icon)

    payload = {
        "schemaVersion": 1,
        "source": "https://dashboardicons.com",
        "repository": f"https://github.com/{REPO}",
        "ref": sha,
        "icons": icons,
    }
    os.makedirs(os.path.dirname(args.out) or ".", exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(payload, handle, ensure_ascii=False, separators=(",", ":"))
        handle.write("\n")

    size = os.path.getsize(args.out)
    print(f"ref      {sha}")
    print(f"icons    {len(icons)} (skipped {len(skipped)} PNG-less: {', '.join(skipped[:6])}…)")
    print(f"written  {args.out} · {size / 1024:.0f} KiB")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
