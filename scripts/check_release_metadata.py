#!/usr/bin/env python3
"""
Checks that the version numbers, CHANGELOG.md and the About feature list agree.

    scripts/check_release_metadata.py [--base GIT_REF]

- versionName is X.Y.Z and versionCode == X*10000 + Y*100 + Z
- CHANGELOG.md has a non-empty "## X.Y.Z" section (it becomes the release notes)
- the English and Ukrainian feature lists (res/values*/about.xml) have the same
  number of items
- with --base (e.g. the PR's target branch): the version never goes down

Run by CI on pull requests and on every build.
"""
import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

GRADLE = "app/build.gradle.kts"
CHANGELOG = "CHANGELOG.md"
ABOUT = {"English": "app/src/main/res/values/about.xml", "Ukrainian": "app/src/main/res/values-uk/about.xml"}


def read_version(text):
    name = re.search(r'^\s*versionName = "([^"]+)"\s*$', text, re.M)
    code = re.search(r"^\s*versionCode = (\d+)\s*$", text, re.M)
    if not name or not code:
        return None, None
    return name.group(1), int(code.group(1))


def changelog_section(text, version):
    lines, on = [], False
    for line in text.splitlines():
        if re.match(r"^## " + re.escape(version) + r"( |$)", line):
            on = True
            continue
        if line.startswith("## "):
            on = False
        if on:
            lines.append(line)
    return "\n".join(lines).strip()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", help="git ref to compare the version with")
    args = parser.parse_args()
    errors = []

    name, code = read_version(open(GRADLE, encoding="utf-8").read())
    if name is None:
        sys.exit(f"{GRADLE}: versionName or versionCode not found (they must be plain literals)")

    parts = re.fullmatch(r"(\d+)\.(\d+)\.(\d+)", name)
    if not parts:
        errors.append(f"versionName {name!r} is not X.Y.Z")
    else:
        major, minor, patch = map(int, parts.groups())
        if minor > 99 or patch > 99:
            errors.append(f"versionName {name}: minor and patch must be below 100")
        expected = major * 10000 + minor * 100 + patch
        if code != expected:
            errors.append(f"versionCode is {code}, but versionName {name} needs {expected} (major*10000 + minor*100 + patch)")

    if not changelog_section(open(CHANGELOG, encoding="utf-8").read(), name):
        errors.append(f'{CHANGELOG} has no "## {name}" section with content (it becomes the release notes)')

    counts = {}
    for language, path in ABOUT.items():
        items = ET.parse(path).getroot().findall("./string-array[@name='about_features']/item")
        counts[language] = len(items)
        if not items:
            errors.append(f"{path}: the feature list is empty")
    if len(set(counts.values())) > 1:
        errors.append(f"The feature lists differ in length: {counts} (update both languages)")

    if args.base:
        base_text = subprocess.run(["git", "show", f"{args.base}:{GRADLE}"], capture_output=True, text=True)
        if base_text.returncode == 0:
            base_name, base_code = read_version(base_text.stdout)
            if base_code is not None and code < base_code:
                errors.append(f"The version goes down: {base_name} ({base_code}) on {args.base} → {name} ({code})")
            elif base_code is not None and code > base_code:
                print(f"Version bump: {base_name} → {name}")

    for e in errors:
        print(f"::error::{e}")
    if errors:
        sys.exit(1)
    print(f"Release metadata OK: {name} (versionCode {code}), changelog and feature lists ({counts['English']} items)")


if __name__ == "__main__":
    main()
