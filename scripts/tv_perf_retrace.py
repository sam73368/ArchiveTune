#!/usr/bin/env python3
import glob
import os
import re
import sys

CLASS_LINE = re.compile(r"^(\S+) -> (\S+):$")
METHOD_LINE = re.compile(r"^\s+(?:\d+:\d+:)?\S+ ([^\s(]+)\(.*\)(?::\d+(?::\d+)?)? -> (\S+)$")
TOKEN = re.compile(r"\b(?:r8|moe\.rukamori)(?:\.[A-Za-z0-9_$<>-]+)+")


def load_mapping(path):
    classes = {}
    current = None
    with open(path, encoding="utf-8", errors="replace") as mapping:
        for line in mapping:
            if line.startswith("#"):
                continue
            match = CLASS_LINE.match(line)
            if match:
                current = {"name": match.group(1), "methods": {}}
                classes[match.group(2)] = current
                continue
            if current is None:
                continue
            match = METHOD_LINE.match(line)
            if match:
                original = match.group(1)
                if "." not in original:
                    original = f"{current['name']}.{original}"
                current["methods"].setdefault(match.group(2), set()).add(original)
    return classes


def retrace_token(token, classes):
    if token in classes:
        return classes[token]["name"]
    if "." not in token:
        return token
    owner, member = token.rsplit(".", 1)
    entry = classes.get(owner)
    if entry is None:
        return token
    names = sorted(entry["methods"].get(member, []))
    if not names:
        return f"{entry['name']}.{member}"
    shown = " | ".join(names[:4])
    return shown if len(names) <= 4 else f"{shown} (+{len(names) - 4})"


def main():
    mapping_path, folder = sys.argv[1], sys.argv[2]
    if not os.path.exists(mapping_path):
        print("no mapping file")
        return
    classes = load_mapping(mapping_path)
    for path in sorted(glob.glob(os.path.join(folder, "profile_*.txt"))):
        if path.endswith("_retraced.txt"):
            continue
        with open(path, encoding="utf-8", errors="replace") as source:
            text = source.read()
        retraced = TOKEN.sub(lambda match: retrace_token(match.group(0), classes), text)
        with open(path[: -len(".txt")] + "_retraced.txt", "w", encoding="utf-8") as target:
            target.write(retraced)
        print(f"retraced {path}")


if __name__ == "__main__":
    main()
