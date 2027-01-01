#!/usr/bin/env python3
"""Collects the English texts of Sightline, and brings all languages up to date with them.

    python3 tools/languages.py          after a change of a text or of a translation
    python3 tools/languages.py check    changes nothing, and fails if a file is not up to date

A language is one file: shared/src/commonMain/composeResources/files/languages/<code>.po. docs/languages.md tells how to make one.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
FOLDER = ROOT / "shared/src/commonMain/composeResources/files/languages"
BRANDS = ("Nikon", "Canon", "Sony")
SYSTEM = {"zh": "zh-Hans"}  # where the systems want to know the script

# Texts in the code that no user sees, or that are the same everywhere
SILENT = re.compile(r"println|Regex\(|@\w+\(|^import |^package |check\(|checkNotNull|step\(|Exception\(|LinkLost\(|Cipher|NSError|"
                    r"makes\(|if \(busy\)|folder / |Folder = |getSharedPreferences|val name = \"[A-Z]\w+\"$|DeviceInfo\.parse|title = \"Sightline\"")
LOUD = re.compile(r"CameraMessage\(")
SAME = {
    "Sightline", "N-Log", "N-Log to Rec.709", "Kelvin", "Exif", "Nikon", "Canon", "Sony", "GitHub", "Av", "Tv", "Fv", "cRAW", "mRAW", "sRAW",
    "Ibis", "Spoonbill", "Heron", "Sunset", "Egret", "Photos", "own photos", "Nikon Z f", "ProRes 422 HQ", "ProRes RAW HQ", "English", "Español", "Norsk", "Nederlands",
}


def texts_of_code():
    """Each text with the files that have it, in the order of the code."""
    found = {}
    sources = [ROOT / "shared/src", ROOT / "camera/src", *(ROOT / "brands" / brand.lower() / "src" for brand in BRANDS)]
    for source in sources:
        for file in sorted(source.rglob("*.kt")):
            if "Test/" in str(file):
                continue
            code = re.sub(r'""".*?"""', "", file.read_text(encoding="utf-8"), flags=re.S)
            code = re.sub(r"/\*.*?\*/", "", code, flags=re.S)
            for line in code.splitlines():
                line = line.strip()
                if line.startswith("//") or SILENT.search(line) and not LOUD.search(line):
                    continue
                for text in re.findall(r'"((?:[^"\\]|\\.)*)"', line):
                    marked = f'tr("{text}"' in line or f'tr(if' in line
                    if text in SAME or "$" in text or re.fullmatch(r"[0-9a-f]{16}", text) or not re.search(r"[A-Za-z]{2}|%1", text):
                        continue
                    if marked or re.match(r"[A-Z][a-z]|\d.*[a-z]{2}|[A-Z&]+ [A-Z]?[a-z]{2}", text) or re.search(r"[A-Za-z]{2,}[.,:]? [a-z]{2,}", text):
                        text = re.sub(r"^([\w-]+( [\w-]+)?) \d+( s)?$", r"\1", text)  # "Custom 3" and "Self-timer 10 s"
                        found.setdefault(text, [])
                        name = str(file.relative_to(ROOT))
                        if name not in found[text]:
                            found[text].append(name)
    return found


def texts_of_recipes():
    path = ROOT / "shared/src/commonMain/composeResources/files/recipes/index.json"
    return {text: [str(path.relative_to(ROOT))] for entry in json.loads(path.read_text(encoding="utf-8")) for text in (entry["group"], entry["about"])}


def texts_of_apple():
    """The questions of iOS, by their keys."""
    plan = (ROOT / "iosApp/project.yml").read_text(encoding="utf-8")
    return dict(re.findall(r"(NS\w+UsageDescription): (.+)", plan))


def quoted(text):
    return '"' + text.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n") + '"'


def read(file):
    """The head of a .po file, and its entries: (maker or None, English) to (translation, comments, fuzzy)."""
    head, entries = "", {}
    for block in re.split(r"\n\s*\n", file.read_text(encoding="utf-8").replace("\r\n", "\n").strip()):
        fields, key = {}, ""
        for line in block.splitlines():
            if line.startswith("#") or '"' not in line:
                continue
            start, rest = line.split('"', 1)
            key = start.strip() or key
            fields[key] = fields.get(key, "") + re.sub(r"\\(.)", lambda m: {"n": "\n"}.get(m[1], m[1]), rest.rsplit('"', 1)[0])
        if "msgid" not in fields:
            continue
        if not fields["msgid"]:
            head = block
            continue
        comments = [line for line in block.splitlines() if re.match(r"# |#$", line)]
        entries[fields.get("msgctxt"), fields["msgid"]] = fields.get("msgstr", ""), comments, "#, fuzzy" in block
    return head, entries


def write(head, entries, texts):
    """The entries in the order of the code. A word of one maker follows the usual one."""
    blocks = [head]
    for text, files in texts.items():
        for maker in (None, *BRANDS):
            if maker and (maker, text) not in entries:
                continue
            word, comments, fuzzy = entries.get((maker, text), ("", [], False))
            lines = comments + ([] if maker else ["#: " + " ".join(files)]) + (["#, fuzzy"] if fuzzy else [])
            blocks.append("\n".join(lines + ([f"msgctxt {quoted(maker)}"] if maker else []) + [f"msgid {quoted(text)}", f"msgstr {quoted(word)}"]))
    return "\n\n".join(blocks) + "\n"


def main():
    check = sys.argv[1:] == ["check"]
    apple = texts_of_apple()
    texts = {**texts_of_code(), **texts_of_recipes(), **{text: ["iosApp/project.yml"] for text in apple.values()}}
    files, problems = {}, []
    files[ROOT / "docs/template.pot"] = write(
        "# The English texts of Sightline. Copy this file to languages/<code>.po for a new language.\n"
        'msgid ""\nmsgstr ""\n"Project-Id-Version: Sightline\\n"\n"Language: \\n"\n"Content-Type: text/plain; charset=UTF-8\\n"', {}, texts)
    codes = []
    for file in sorted(FOLDER.glob("*.po")):
        codes.append(file.stem)
        head, entries = read(file)
        for (maker, text), (word, _, fuzzy) in entries.items():
            if text not in texts:
                print(f"{file.name}: gone from the app: {text}")
            elif word and not fuzzy and sorted(re.findall(r"%\d", text)) != sorted(re.findall(r"%\d", word)):
                problems.append(f"{file.name}: the values %1, %2 are not the same: {text}")
            if maker and maker not in BRANDS:
                problems.append(f"{file.name}: no maker {maker}: {text}")
        files[file] = write(head, entries, texts)
        done = sum(1 for text in texts if entries.get((None, text), ("",))[0] and not entries[None, text][2])
        print(f"{file.name}: {done} of {len(texts)} texts" + "".join(f"\n    open: {t}" for t in texts if not entries.get((None, t), ("",))[0])[:2000])
        words = {key: entries.get((None, text), ("",))[0] for key, text in apple.items()}
        files[ROOT / f"iosApp/App/{SYSTEM.get(file.stem, file.stem)}.lproj/InfoPlist.strings"] = (
            "/* tools/languages.py makes this file */\n" + "".join(f"{key} = {quoted(word)};\n" for key, word in words.items() if word))
    files[ROOT / "androidApp/src/main/res/xml/languages.xml"] = (
        '<?xml version="1.0" encoding="utf-8"?>\n<!-- tools/languages.py makes this file -->\n<locale-config xmlns:android="http://schemas.android.com/apk/res/android">\n'
        + "".join(f'    <locale android:name="{SYSTEM.get(code, code)}" />\n' for code in ["en", *codes]) + "</locale-config>\n")
    kotlin = (ROOT / "shared/src/commonMain/kotlin/sightline/Language.kt").read_text(encoding="utf-8")
    listed = re.findall(r'"([\w-]+)" to "', re.search(r"val languages = mapOf\((.*)\)", kotlin)[1])
    if sorted(listed) != sorted(["en", *codes]):
        problems.append(f"Language.kt lists {sorted(listed)}, and the files are {sorted(['en', *codes])}")
    for path, text in files.items():
        if not path.exists() or path.read_text(encoding="utf-8") != text:
            if check:
                problems.append(f"Not up to date: {path.relative_to(ROOT)}. Run python3 tools/languages.py")
            else:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(text, encoding="utf-8")
                print(f"wrote {path.relative_to(ROOT)}")
    print("\n".join(problems))
    sys.exit(1 if problems else 0)


if __name__ == "__main__":
    main()
