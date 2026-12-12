#!/usr/bin/env python3
"""Refresh EhViewer's managed host table from the XSJ EhHosts.java source."""

from __future__ import annotations

import ipaddress
import json
import re
import urllib.request
from pathlib import Path

REPOSITORY = "xiaojieonly/Ehviewer_CN_SXJ"
BRANCH = "BiLi_PC_Gamer"
SOURCE_PATH = "app/src/main/java/com/hippo/ehviewer/client/EhHosts.java"
TARGET = Path("app/src/main/kotlin/com/hippo/ehviewer/ktor/EhHostsConfig.kt")
START_MARKER = "// BEGIN XSJ MANAGED HOST MAPPINGS"
END_MARKER = "// END XSJ MANAGED HOST MAPPINGS"
HOSTS = (
    "e-hentai.org",
    "repo.e-hentai.org",
    "forums.e-hentai.org",
    "upld.e-hentai.org",
    "ehgt.org",
    "exhentai.org",
    "upld.exhentai.org",
    "s.exhentai.org",
    "raw.githubusercontent.com",
)


def fetch(url: str) -> bytes:
    request = urllib.request.Request(url, headers={"User-Agent": "EhViewer-XSJ-host-sync"})
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read()


def source_snapshot() -> tuple[str, str]:
    api_url = f"https://api.github.com/repos/{REPOSITORY}/commits/{BRANCH}"
    metadata = json.loads(fetch(api_url))
    commit = metadata.get("sha", "")
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("XSJ API returned an invalid commit SHA")
    raw_url = f"https://raw.githubusercontent.com/{REPOSITORY}/{commit}/{SOURCE_PATH}"
    return commit, fetch(raw_url).decode("utf-8")


def parse_hosts(source: str) -> dict[str, list[str]]:
    source = re.sub(
        r'"(?:\\.|[^"\\])*"|/\*.*?\*/|//[^\r\n]*',
        lambda match: match.group(0) if match.group(0).startswith('"') else "",
        source,
        flags=re.DOTALL,
    )
    parsed: dict[str, list[str]] = {}
    statement = re.compile(
        r'\bput\s*\(\s*map\s*,\s*"([^"]+)"\s*,(.*?)\)\s*;',
        re.DOTALL,
    )
    for match in statement.finditer(source):
        hostname, arguments = match.groups()
        if hostname not in HOSTS:
            continue
        if hostname in parsed:
            raise ValueError(f"XSJ source contains duplicate host entry: {hostname}")
        values = re.findall(r'"([^"]+)"', arguments)
        addresses = list(dict.fromkeys(str(ipaddress.ip_address(value)) for value in values))
        if not addresses:
            raise ValueError(f"XSJ source has no addresses for {hostname}")
        parsed[hostname] = addresses
    missing = set(HOSTS) - parsed.keys()
    if missing:
        raise ValueError(f"XSJ source is missing host entries: {', '.join(sorted(missing))}")
    return {hostname: parsed[hostname] for hostname in HOSTS}


def render_block(hosts: dict[str, list[str]], commit: str) -> str:
    lines = [
        START_MARKER,
        "// Source project: Ehviewer_CN_SXJ",
        f"// Source branch: {BRANCH}",
        f"// Source commit: {commit}",
        "internal val builtInHosts: Map<String, List<InetAddress>> = mapOf(",
    ]
    for hostname, addresses in hosts.items():
        lines.append(f'    "{hostname}" to listOf(')
        lines.extend(f'        "{address}",' for address in addresses)
        lines.append(f'    ).map {{ it.toHostAddress("{hostname}") }},')
    lines.extend((")", END_MARKER))
    return "\n".join(lines)


def update_target(target: Path, source: str, commit: str) -> bool:
    block = render_block(parse_hosts(source), commit)
    content = target.read_text(encoding="utf-8")
    if content.count(START_MARKER) != 1 or content.count(END_MARKER) != 1:
        raise ValueError(f"Expected exactly one managed block in {target}")
    start = content.index(START_MARKER)
    end = content.index(END_MARKER, start) + len(END_MARKER)
    updated = content[:start] + block + content[end:]
    if updated == content:
        return False
    target.write_text(updated, encoding="utf-8")
    return True


def main() -> None:
    commit, source = source_snapshot()
    changed = update_target(TARGET, source, commit)
    print(f"{'Updated' if changed else 'Already current'} XSJ host mappings at {commit}")


if __name__ == "__main__":
    main()
