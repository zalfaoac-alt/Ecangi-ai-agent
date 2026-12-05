"""Guard Android's system backup policy. The user-controlled encrypted export is separate."""
from pathlib import Path
from xml.etree import ElementTree as ET
import sys

ANDROID = "{http://schemas.android.com/apk/res/android}"
DOMAINS = {
    "root", "file", "database", "sharedpref", "external", "device_root",
    "device_file", "device_database", "device_sharedpref",
}


def checked_rules(section, label):
    if section is None:
        return [f"{label}: missing backup rules"]
    entries = list(section)
    whole = {rule.get("domain") for rule in entries if rule.tag == "exclude" and rule.get("path") == "."}
    if whole != DOMAINS or len(entries) != len(DOMAINS):
        return [f"{label}: must exclude every supported domain; missing {sorted(DOMAINS - whole)}"]
    return []


def issues(root):
    main = root / "app/src/main"
    application = ET.parse(main / "AndroidManifest.xml").getroot().find("application")
    failures = []
    if application is None or application.get(ANDROID + "allowBackup") != "false":
        failures.append("application: keep allowBackup=false")
    for attr, expected, sections in [
        ("fullBackupContent", "full-backup-content", []),
        ("dataExtractionRules", "data-extraction-rules", ["cloud-backup", "device-transfer"]),
    ]:
        value = application.get(ANDROID + attr, "") if application is not None else ""
        if not value.startswith("@xml/") or not value[5:].isidentifier():
            failures.append(f"application: missing structured {attr} policy")
            continue
        rules = ET.parse(main / "res/xml" / f"{value[5:]}.xml").getroot()
        if rules.tag != expected:
            failures.append(f"{attr}: unexpected rules element {rules.tag}")
        elif sections:
            for name in sections:
                failures += checked_rules(rules.find(name), name)
        else:
            failures += checked_rules(rules, attr)
    return failures


if __name__ == "__main__":
    repo = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).resolve().parents[2]
    errors = issues(repo)
    for error in errors:
        print(error, file=sys.stderr)
    if errors:
        sys.exit(1)
    print("Android system backup exclusions verified for legacy, cloud and device transfer.")
