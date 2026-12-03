#!/usr/bin/env python3
"""Fails when a Kotlin function is too long to read in one go.

    python3 tools/long-functions.py        lists every function of MAX_LINES or more, exits 1 if any
    python3 tools/long-functions.py 20     lists the 20 longest functions instead, and always exits 0

A function's length runs from its `fun` line to its closing line, as Red Cap's tools/sizes.js counts it.
"""
import re
import sys
from pathlib import Path

MAX_LINES = 68
ROOT = Path(__file__).resolve().parent.parent / "app" / "src"
CONTINUATION = (".", "?.", "?:", "&&", "||", "+", "-", "*", "/")


def blank_out(src):
    """The source with comments and string/char literals replaced by spaces, line breaks kept."""
    out, i, n = list(src), 0, len(src)

    def blank(a, b):
        for k in range(a, b):
            if out[k] != "\n":
                out[k] = " "

    def string_end(i, raw):
        # i is just past the opening quote(s); returns the index just past the closing quote(s)
        quote = '"""' if raw else '"'
        while i < n:
            if not raw and src[i] == "\\":
                i += 2
            elif src.startswith("${", i):
                i = template_end(i + 2)
            elif src.startswith(quote, i):
                return i + len(quote)
            else:
                i += 1
        return n

    def template_end(i):
        depth = 1
        while i < n and depth:
            if src.startswith('"""', i):
                i = string_end(i + 3, True)
            elif src[i] == '"':
                i = string_end(i + 1, False)
            else:
                depth += {"{": 1, "}": -1}.get(src[i], 0)
                i += 1
        return i

    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i)
            j = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
        elif src.startswith('"""', i):
            j = string_end(i + 3, True)
        elif src[i] == '"':
            j = string_end(i + 1, False)
        elif src[i] == "'":
            m = re.match(r"'(\\u[0-9a-fA-F]{4}|\\.|[^\\'])'", src[i:])
            j = i + (m.end() if m else 1)
        else:
            i += 1
            continue
        blank(i, j)
        i = j
    return "".join(out)


def body_end(code, i):
    """Index of the last character of the function whose parameter list opens at i, or None if it has no body."""
    n, depth = len(code), 0
    while i < n:
        c = code[i]
        if c in "([":
            depth += 1
        elif c in ")]":
            depth -= 1
        elif depth == 0:
            if c == "{":
                return matching_brace(code, i)
            if c == "=" and code[i + 1] != "=":
                return expression_end(code, i + 1)
            if c in "\n}":
                return None
        i += 1
    return None


def matching_brace(code, i):
    depth = 0
    for j in range(i, len(code)):
        depth += {"{": 1, "}": -1}.get(code[j], 0)
        if depth == 0:
            return j
    return len(code) - 1


def expression_end(code, i):
    depth = 0
    for j in range(i, len(code)):
        depth += {"{": 1, "(": 1, "[": 1, "}": -1, ")": -1, "]": -1}.get(code[j], 0)
        if code[j] == "\n" and depth == 0 and code[i:j].strip():
            if not code[j + 1 :].lstrip(" \t").startswith(CONTINUATION):
                return j - 1
    return len(code) - 1


def functions(path):
    code = blank_out(path.read_text())
    for m in re.finditer(r"\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(", code):
        end = body_end(code, m.end() - 1)
        if end is not None:
            first = code.count("\n", 0, m.start()) + 1
            last = code.count("\n", 0, end) + 1
            yield last - first + 1, m.group(1), path.relative_to(ROOT.parent.parent), first


def main():
    found = sorted((f for p in ROOT.rglob("*.kt") for f in functions(p)), key=lambda f: -f[0])
    top = int(sys.argv[1]) if len(sys.argv) > 1 else None
    shown = found[:top] if top else [f for f in found if f[0] >= MAX_LINES]
    for lines, name, path, line in shown:
        print(f"{lines:5}  {name}  {path}:{line}")
    if top is None and shown:
        print(f"{len(shown)} function(s) of {MAX_LINES} lines or more: split them into named parts.")
        sys.exit(1)


main()
