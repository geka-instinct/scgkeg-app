#!/usr/bin/env python3
"""i18n build gate (12 languages).

Fails the build if:
- a UI literal passed to text/button/chip/toast/sectionHeader/
  expandable/statCard/rateInput in MainActivity.kt has no entry in
  the Egyptian Arabic table (I18n.kt AR map) or in any Lang*.kt table;
- the ten Lang*.kt tables do not all carry exactly the same key set,
  or that set does not cover every Arabic-table key;
- a translation's $placeholder count differs from its English key.

English is the base language (source strings are the keys), Egyptian
Arabic lives in I18n.kt, the other ten languages in Lang*.kt.
Proper names and already-non-English strings are exempt as UI
literals. Plain-summary sentence templates are part of the Lang*.kt
key set (Arabic summaries are generated natively by Plain.kt).
"""
import re, sys, pathlib

root = pathlib.Path(__file__).resolve().parent.parent
src = root / "app/src/main/java/com/geka/scgkeg"
main = (src / "MainActivity.kt").read_text()
i18n = (src / "I18n.kt").read_text()

ENTRY = re.compile(r'"((?:[^"\\]|\\.)*)"\s+to\s+"((?:[^"\\]|\\.)*)"')

def unesc(s):
    return (s.replace("\\n", "\n").replace('\\"', '"')
            .replace("\\$", "$").replace("\\\\", "\\"))

def entries(text):
    return {unesc(k): unesc(v) for k, v in ENTRY.findall(text)}

ar_section = i18n[i18n.index("private val AR:"):]
ar = entries(ar_section)

lang_files = {
    "es": "LangEs.kt", "it": "LangIt.kt", "fr": "LangFr.kt",
    "de": "LangDe.kt", "nl": "LangNl.kt", "ru": "LangRu.kt",
    "zh": "LangZh.kt", "ja": "LangJa.kt", "ko": "LangKo.kt",
    "fa": "LangFa.kt",
}
tables = {}
errors = []
for code, fname in lang_files.items():
    path = src / fname
    if not path.exists():
        errors.append(f"missing translation file {fname}")
        continue
    tables[code] = entries(path.read_text())

if tables:
    ref_code, ref = next(iter(tables.items()))
    for code, table in tables.items():
        missing = set(ref) - set(table)
        extra = set(table) - set(ref)
        if missing:
            errors.append(f"{code}: {len(missing)} keys missing vs {ref_code}, e.g. {sorted(missing)[:3]}")
        if extra:
            errors.append(f"{code}: {len(extra)} extra keys vs {ref_code}, e.g. {sorted(extra)[:3]}")
        not_in_ar_covered = set(ar) - set(table)
        if not_in_ar_covered:
            errors.append(f"{code}: {len(not_in_ar_covered)} Arabic-table keys not covered, e.g. {sorted(not_in_ar_covered)[:3]}")
    # placeholder parity
    ph = re.compile(r"\$\{[^}]+\}|\$[A-Za-z_][A-Za-z0-9_]*")
    for code, table in tables.items():
        for key, value in table.items():
            if len(ph.findall(key)) != len(ph.findall(value)):
                errors.append(f"{code}: placeholder count differs for {key!r}")
                break

# UI literals in MainActivity must be covered everywhere.
exempt = {"", "SCGKEG", "@GEKA_EP · t.me/SCGKEG", "—", "…",
          "redirect", "redirect-all", "probe", "probe-ips",
          "redirect-altport", "dnat-gateway", "dnat-loopback",
          "all-http-redirect", "pin", "password"}
missing_ui = []
for m in re.finditer(r'\b(button|sectionHeader|chip|text|expandable|statCard|toast|rateInput)\s*\(', main):
    i = m.end(); depth = 1; j = i; instr = False; esc = False
    while j < len(main) and depth > 0:
        c = main[j]
        if instr:
            if esc: esc = False
            elif c == "\\": esc = True
            elif c == '"': instr = False
        else:
            if c == '"': instr = True
            elif c == "(": depth += 1
            elif c == ")": depth -= 1
        j += 1
    arg = main[i:j-1]
    lits = re.findall(r'"((?:[^"\\]|\\.)*)"', arg)
    if not lits:
        continue
    parts = re.split(r'"(?:[^"\\]|\\.)*"', arg)
    joined = lits[0]
    for k in range(1, len(lits)):
        if "+" in parts[k] and "," not in parts[k].split("+")[0]:
            joined += lits[k]
        else:
            break
    joined = unesc(joined)
    if joined in exempt or "$" in joined:
        continue
    if any(ord(c) > 127 for c in joined):
        continue
    if joined not in ar:
        missing_ui.append(("ar-EG", joined))
    for code, table in tables.items():
        if joined not in table:
            missing_ui.append((code, joined))

if missing_ui:
    for code, s in sorted(set(missing_ui)):
        errors.append(f"UI string missing in {code}: {s!r}")

# FAQ completeness: every topic id in Faq.kt must exist in every
# Faq<Lang>.kt table (English/Arabic live in Faq.kt itself).
faq = (src / "Faq.kt").read_text() if (src / "Faq.kt").exists() else ""
topic_ids = re.findall(r'Topic\("([a-z0-9-]+)",', faq)
if not topic_ids:
    errors.append("FAQ: no topics found in Faq.kt")
for code, fname in [("es","FaqEs.kt"),("it","FaqIt.kt"),("fr","FaqFr.kt"),
                    ("de","FaqDe.kt"),("nl","FaqNl.kt"),("ru","FaqRu.kt"),
                    ("zh","FaqZh.kt"),("ja","FaqJa.kt"),("ko","FaqKo.kt"),
                    ("fa","FaqFa.kt")]:
    path = src / fname
    if not path.exists():
        errors.append(f"FAQ: missing {fname}")
        continue
    ids = re.findall(r'"([a-z0-9-]+)"\s+to\s+\(', path.read_text())
    if ids != topic_ids:
        errors.append(f"FAQ {code}: ids {ids} != topics {topic_ids}")

if errors:
    print("ERROR: i18n check failed:", file=sys.stderr)
    for e in errors:
        print("  " + e, file=sys.stderr)
    sys.exit(1)

counts = ", ".join(f"{c}={len(t)}" for c, t in sorted(tables.items()))
print(f"i18n check OK: 12 languages, ar-EG={len(ar)} keys, {counts}, FAQ={len(topic_ids)} topics x12")
