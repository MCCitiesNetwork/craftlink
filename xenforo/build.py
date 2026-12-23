#!/usr/bin/env python3
"""Builds the installable add-on zip.

Sets addon.json's version from plugin/gradle.properties, generates _data/templates.xml
from dev/templates/{public,admin}/*.{html,less} and _data/phrases.xml from dev/phrases.json,
checks the _data XML, macro calls and phrases, compiles every template and loads every class
with XenForo's own code (dev/check.php), then writes
dist/craftlink-<version>.zip with the upload/ folder XenForo expects.

Usage: python3 build.py
"""

import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path
from xml.etree import ElementTree
from xml.sax.saxutils import quoteattr

ROOT = Path(__file__).resolve().parent
ADDON_DIR = ROOT / "upload/src/addons/MinecraftCitiesNetwork/craftlink"
PLUGIN_PROPERTIES = ROOT.parent / "plugin/gradle.properties"
DATA_DIR = ADDON_DIR / "_data"
TEMPLATE_DIR = ROOT / "dev/templates"
PHRASES_FILE = ROOT / "dev/phrases.json"
DIST_DIR = ROOT / "dist"


def main():
    addon = write_addon_version()
    version = (addon["version_id"], addon["version_string"])

    errors = []
    write_templates(version)
    write_phrases(version)
    check_data_files(errors)
    check_macro_calls(errors)
    check_addon_phrases(errors)
    run_xenforo_checks(errors)

    if errors:
        print("Build failed:")
        for error in errors:
            print(f"  - {error}")
        sys.exit(1)

    zip_path = write_zip(addon["version_string"])
    print(f"Built {zip_path.relative_to(ROOT)}")


def write_addon_version():
    """The plugin and add-on ship together, so addon.json takes its version from plugin/gradle.properties.

    1.2.3 (or 1.2.3-SNAPSHOT) becomes version_string 1.2.3 and XenForo's version_id 1020370.
    """
    match = re.search(r"^version=(\d+)\.(\d+)\.(\d+)", PLUGIN_PROPERTIES.read_text(), re.MULTILINE)
    if not match:
        sys.exit(f"No x.y.z version in {PLUGIN_PROPERTIES}")
    major, minor, patch = (int(part) for part in match.groups())
    addon_path = ADDON_DIR / "addon.json"
    addon = json.loads(addon_path.read_text())
    addon["version_string"] = f"{major}.{minor}.{patch}"
    addon["version_id"] = major * 1000000 + minor * 10000 + patch * 100 + 70
    addon_path.write_text(json.dumps(addon, indent=4) + "\n")
    return addon


def cdata(text):
    # "]]>" can't appear inside CDATA; split it across two sections
    return "<![CDATA[" + text.replace("]]>", "]]]]><![CDATA[>") + "]]>"


def write_templates(version):
    rows = []
    for path in sorted(list(TEMPLATE_DIR.glob("*/*.html")) + list(TEMPLATE_DIR.glob("*/*.less"))):
        template_type = path.parent.name
        title = path.stem if path.suffix == ".html" else path.name
        text = path.read_text().rstrip("\n")
        rows.append(
            f'  <template type={quoteattr(template_type)} title={quoteattr(title)} '
            f'version_id="{version[0]}" version_string={quoteattr(version[1])}>{cdata(text)}</template>'
        )

    write_xml(DATA_DIR / "templates.xml", "templates", rows)


def write_phrases(version):
    phrases = json.loads(PHRASES_FILE.read_text())
    rows = [
        f'  <phrase title={quoteattr(title)} version_id="{version[0]}" '
        f'version_string={quoteattr(version[1])}>{cdata(text)}</phrase>'
        for title, text in sorted(phrases.items())
    ]
    write_xml(DATA_DIR / "phrases.xml", "phrases", rows)


def write_xml(path, root, rows):
    body = "\n".join(rows)
    path.write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<{root}>\n{body}\n</{root}>\n')


def check_macro_calls(errors):
    """Calls to this add-on's macros must name a real macro and pass its required args."""
    definitions = {}
    calls = []
    for path in sorted(TEMPLATE_DIR.glob("*/*.html")):
        text = path.read_text()
        for match in re.finditer(r"<xf:macro\b((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>", text):
            attrs = match.group(1)
            line = text.count("\n", 0, match.start()) + 1
            macro_id = re.search(r'\bid="([^"]+)"', attrs)
            if not macro_id:
                errors.append(f"{path.name}: line {line}: macro without id")
            elif attrs.rstrip().endswith("/"):
                calls.append((path.stem, line, macro_id.group(1), set(re.findall(r"\barg-(\w+)=", attrs))))
            else:
                required = set(re.findall(r'\barg-(\w+)="!"', attrs))
                definitions[(path.stem, macro_id.group(1))] = required

    for template, line, macro_id, passed in calls:
        target_template, _, name = macro_id.rpartition("::")
        target_template = target_template or template
        if not target_template.startswith("mcn_craftlink_"):
            continue
        required = definitions.get((target_template, name))
        if required is None:
            errors.append(f"{template}: line {line}: macro {macro_id} doesn't exist")
        elif required - passed:
            missing = ", ".join(sorted(required - passed))
            errors.append(f"{template}: line {line}: macro {macro_id} is missing: {missing}")


def check_addon_phrases(errors):
    """Every mcn_craftlink_ phrase used in templates or PHP must be defined."""
    defined = set(json.loads(PHRASES_FILE.read_text()))
    sources = list(TEMPLATE_DIR.glob("*/*.html")) + list(ADDON_DIR.rglob("*.php")) + list(DATA_DIR.glob("template_modifications.xml"))
    for path in sources:
        for name in re.findall(r"phrase\(\s*'(mcn_craftlink_[^']+)'", path.read_text()):
            # A trailing colon or ellipsis is added by XenForo to the base phrase
            if name.rstrip(":.") not in defined:
                errors.append(f"{path.name}: phrase {name} isn't defined")


def run_xenforo_checks(errors):
    """Runs dev/check.php: XenForo's real compiler, and every class loaded against XenForo.

    Needs PHP and a XenForo package: the zip named by XF_PACKAGE (CI), else xenforo_*.zip in the
    shared xenforo-dev folder (or this one). The classes that extend Advanced Forms are checked too
    if its zip (Snog-Forms-*.zip) is there. Both are licensed, so they are never committed here.
    """
    # The zip lives in the shared xenforo-dev folder, three levels up (xenforo/ sits inside the repo),
    # or in this folder
    folders = (ROOT.parent.parent.parent, ROOT)
    package = (Path(os.environ["XF_PACKAGE"]) if os.environ.get("XF_PACKAGE")
               else next((p for folder in folders for p in folder.glob("xenforo_*.zip")), None))
    if not package or not shutil.which("php"):
        errors.append("can't run dev/check.php: needs php and xenforo_*.zip")
        return
    forms = next((p for folder in folders for p in folder.glob("Snog-Forms-*.zip")), None)

    with tempfile.TemporaryDirectory() as temp:
        with zipfile.ZipFile(package) as archive:
            archive.extractall(Path(temp) / "xenforo")
        command = ["php", str(ROOT / "dev/check.php"), str(Path(temp) / "xenforo/upload/src")]
        if forms:
            with zipfile.ZipFile(forms) as archive:
                archive.extractall(Path(temp) / "forms")
            command.append(str(Path(temp) / "forms/upload/src/addons"))

        result = subprocess.run(command, capture_output=True, text=True)

    print(result.stdout.strip())
    if result.returncode:
        errors.append(f"dev/check.php failed:\n{result.stdout}{result.stderr}")


def check_data_files(errors):
    for path in sorted(DATA_DIR.glob("*.xml")):
        try:
            ElementTree.parse(path)
        except ElementTree.ParseError as e:
            errors.append(f"_data/{path.name}: {e}")


def write_zip(version_string):
    DIST_DIR.mkdir(exist_ok=True)
    # version_string is plain digits and dots: write_addon_version() makes it.
    zip_path = DIST_DIR / f"craftlink-{version_string}.zip"

    upload = ROOT / "upload"
    files = [path for path in sorted(upload.rglob("*"))
             if path.is_file() and (not path.name.startswith(".") or path.name == ".htaccess")
             and path.name != "hashes.json"]
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as archive:
        for path in files:
            archive.write(path, path.relative_to(ROOT))
        archive.writestr(str((ADDON_DIR / "hashes.json").relative_to(ROOT)), file_hashes(upload, files))

    return zip_path


def file_hashes(upload, files):
    """hashes.json as XenForo's release builder writes it (XF\\Service\\AddOn\\HashGeneratorService),
    so the forum's file health check covers the add-on: each file's sha256 with carriage returns
    removed, keyed by its path below upload/."""
    hashes = {str(path.relative_to(upload)): hashlib.sha256(path.read_bytes().replace(b"\r", b"")).hexdigest()
              for path in files}
    return json.dumps(dict(sorted(hashes.items(), key=lambda item: item[0].lower())), indent=4)


if __name__ == "__main__":
    main()
