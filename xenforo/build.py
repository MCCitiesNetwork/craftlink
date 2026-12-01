#!/usr/bin/env python3
"""Builds the installable add-on zip.

Generates _data/templates.xml from dev/templates/{public,admin}/*.{html,less} and
_data/phrases.xml from dev/phrases.json, checks that every _data file is
valid XML and that template tags are balanced, then writes
dist/craftlink-<version>.zip with the upload/ folder XenForo expects. Also checks
that the add-on and the plugin carry the same version.

Usage: python3 build.py
"""

import json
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

# Tags that never have a closing tag in XenForo template syntax
VOID_XF_TAGS = {"else", "elseif"}

# XF\\Template\\Compiler's tag map (2.3.4), plus the child tags its builders accept
KNOWN_XF_TAGS = set("""
    ad assetupload assetuploadrow avatar breadcrumb button callback captcha captcharow
    checkbox checkboxrow copyright codeeditor codeeditorrow corejs csrf css datalist
    datarow date dateinput dateinputrow datetimeinput datetimeinputrow description
    editor editorrow extends extension extensionparent extensionvalue fa foreach form
    formrow h1 head hiddenval if include inforow js likes macro mustache numberbox
    numberboxrow page pageaction pagenav passwordbox passwordboxrow prefixinput
    prefixinputrow profilebanner radio radiorow radiotabs react reaction reactions
    redirect select selectrow set showignored sidebar sidenav submitrow telbox
    telboxrow textarea textarearow textbox textboxrow timeinput timeinputrow title
    tokeninput tokeninputrow trim upload uploadrow useractivity userblurb userbanners
    username usertitle widget widgetpos wrap
    else elseif option options dependent optgroup contentcheck cell main delete toggle
    action popup label hint explain html afterhint beforehtml afterhtml
""".split())



def main():
    addon = json.loads((ADDON_DIR / "addon.json").read_text())
    version = (addon["version_id"], addon["version_string"])

    errors = []
    check_plugin_version(addon["version_string"], errors)
    write_templates(version, errors)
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


def check_plugin_version(version_string, errors):
    """Both halves ship together, so addon.json must match plugin/gradle.properties (without -SNAPSHOT)."""
    match = re.search(r"^version=(.+)$", PLUGIN_PROPERTIES.read_text(), re.MULTILINE)
    plugin_version = match.group(1).strip().removesuffix("-SNAPSHOT") if match else None
    if plugin_version != version_string:
        errors.append(f"addon.json version {version_string} doesn't match the plugin's {plugin_version}")


def cdata(text):
    # "]]>" can't appear inside CDATA; split it across two sections
    return "<![CDATA[" + text.replace("]]>", "]]]]><![CDATA[>") + "]]>"


def write_templates(version, errors):
    rows = []
    for path in sorted(list(TEMPLATE_DIR.glob("*/*.html")) + list(TEMPLATE_DIR.glob("*/*.less"))):
        template_type = path.parent.name
        title = path.stem if path.suffix == ".html" else path.name
        text = path.read_text().rstrip("\n")
        errors.extend(f"{template_type}:{title}: {e}" for e in check_tag_balance(text))
        errors.extend(f"{template_type}:{title}: {e}" for e in check_compiler_rules(text))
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


def check_tag_balance(text):
    """Reports unclosed or mismatched <xf:...> tags. A light check, not a compile."""
    errors = []
    stack = []
    for match in re.finditer(r"<(/?)xf:([a-z]+)\b((?:[^>\"']|\"[^\"]*\"|'[^']*')*)>", text):
        closing, tag, attrs = match.group(1), match.group(2), match.group(3)
        line = text.count("\n", 0, match.start()) + 1
        if closing:
            if not stack or stack[-1][0] != tag:
                expected = stack[-1][0] if stack else "nothing"
                errors.append(f"line {line}: </xf:{tag}> closes {expected}")
            else:
                stack.pop()
        elif not attrs.rstrip().endswith("/") and tag not in VOID_XF_TAGS:
            stack.append((tag, line))
    errors.extend(f"line {line}: <xf:{tag}> is never closed" for tag, line in stack)
    return errors


def check_compiler_rules(text):
    """Rules XenForo's template compiler enforces at install time."""
    errors = []
    for match in re.finditer(r"(?<![\\w_])phrase\(\s*(?!'[^']+'\s*[,)])", text):
        line = text.count("\n", 0, match.start()) + 1
        errors.append(f"line {line}: phrase name must be literal (use phrase_dynamic for computed names)")
    for match in re.finditer(r"</?xf:([a-z0-9]+)", text):
        if match.group(1) not in KNOWN_XF_TAGS:
            line = text.count("\n", 0, match.start()) + 1
            errors.append(f"line {line}: unknown tag <xf:{match.group(1)}>")
    return errors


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

    Needs PHP and a XenForo package (xenforo_*.zip) in the shared xenforo-dev
    folder (or this one). It is licensed, so it is never committed.
    """
    # The zip lives in the shared xenforo-dev folder, three levels up (xenforo/ sits inside the repo),
    # or in this folder
    folders = (ROOT.parent.parent.parent, ROOT)
    package = next((p for folder in folders for p in folder.glob("xenforo_*.zip")), None)
    if not package or not shutil.which("php"):
        errors.append("can't run dev/check.php: needs php and xenforo_*.zip")
        return

    for path in ROOT.joinpath("upload").rglob("*.php"):
        result = subprocess.run(["php", "-l", str(path)], capture_output=True, text=True)
        if result.returncode:
            errors.append(f"{path.name}: {result.stdout.strip()}")

    with tempfile.TemporaryDirectory() as temp:
        with zipfile.ZipFile(package) as archive:
            archive.extractall(Path(temp) / "xenforo")

        result = subprocess.run(
            ["php", str(ROOT / "dev/check.php"), str(Path(temp) / "xenforo/upload/src")],
            capture_output=True, text=True,
        )

    print(result.stdout.strip())
    if result.returncode:
        errors.append(f"dev/check.php failed:\n{result.stdout}{result.stderr}")

    for test in sorted(ROOT.joinpath("dev").glob("test_*.php")):
        tests = subprocess.run(["php", str(test)], capture_output=True, text=True)
        print(tests.stdout.strip().splitlines()[-1] if tests.stdout.strip() else f"{test.name}: no test output")
        if tests.returncode:
            errors.append(f"dev/{test.name} failed:\n{tests.stdout}{tests.stderr}")


def check_data_files(errors):
    for path in sorted(DATA_DIR.glob("*.xml")):
        try:
            ElementTree.parse(path)
        except ElementTree.ParseError as e:
            errors.append(f"_data/{path.name}: {e}")


def write_zip(version_string):
    DIST_DIR.mkdir(exist_ok=True)
    safe_version = re.sub(r"[^A-Za-z0-9.]+", "-", version_string)
    zip_path = DIST_DIR / f"craftlink-{safe_version}.zip"

    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as archive:
        for path in sorted((ROOT / "upload").rglob("*")):
            if path.is_file() and path.name != ".DS_Store":
                archive.write(path, path.relative_to(ROOT))

    return zip_path


if __name__ == "__main__":
    main()
