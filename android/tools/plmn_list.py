#!/usr/bin/env python3
"""
Builds app/src/main/assets/plmn.tsv: MCC → country (ISO 3166) and MCC+MNC → network name.

Sources (Apache 2.0, the Android Open Source Project): the carrier ID list (assets/latest_carrier_id/carrier_list.textpb
of packages/providers/TelephonyProvider) and MccTable.java (frameworks/opt/telephony). Downloaded when no paths are
given:

    python3 tools/plmn_list.py [carrier_list.textpb MccTable.java]

A code's name is the carrier the list matches by the code alone (the network's owner); where every entry also asks
for a GID, SPN or IMSI prefix (MVNOs on the network), the name most of them carry. FIXES override names the list keeps
from before a rename.
"""
import base64
import codecs
import collections
import os
import re
import sys
import urllib.request

BASE = "https://android.googlesource.com/platform"
CARRIERS = BASE + "/packages/providers/TelephonyProvider/+/refs/heads/main/assets/latest_carrier_id/carrier_list.textpb?format=TEXT"
MCC_TABLE = BASE + "/frameworks/opt/telephony/+/refs/heads/main/src/java/com/android/internal/telephony/MccTable.java?format=TEXT"

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "plmn.tsv")

FIXES = {
    "25501": "Vodafone",
    "25502": "Kyivstar",
    "25503": "Kyivstar",
    "25504": "Intertelecom",
    "25505": "Kyivstar",
    "25506": "lifecell",
    "25507": "3Mob",
    "25521": "PEOPLEnet",
    # Latin script for the names the list writes in Cyrillic.
    "25001": "MTS",
    "25099": "Beeline",
}

# Attribute keys that do not narrow the match to part of the code's subscribers.
NOT_NARROWING = {"mccmnc_tuple", "privilege_access_rule"}


def fetch(url):
    # googlesource serves ?format=TEXT as base64.
    with urllib.request.urlopen(url, timeout=60) as response:
        return base64.b64decode(response.read()).decode("utf-8")


def unquote(raw):
    # Text-format strings: UTF-8, some non-ASCII written as octal escapes of its bytes.
    return codecs.escape_decode(raw.encode("utf-8"))[0].decode("utf-8")


def carriers(text):
    for block in re.split(r"\ncarrier_id \{", "\n" + text)[1:]:
        cid = int(re.search(r"canonical_id: (\d+)", block).group(1))
        name = re.search(r'carrier_name: "((?:[^"\\]|\\.)*)"', block)
        if not name:
            continue
        for attribute in re.findall(r"carrier_attribute \{(.*?)\n  \}", block, re.S):
            codes = re.findall(r'mccmnc_tuple: "(\d+)"', attribute)
            keys = set(re.findall(r"^\s+(\w+):", attribute, re.M))
            yield cid, unquote(name.group(1)).strip(), codes, not (keys - NOT_NARROWING)


def countries(source):
    return {int(mcc): iso for mcc, iso in re.findall(r'new MccEntry\((\d+),\s*"([a-z]{2})"', source)}


def clean(name, iso):
    # "T-Mobile - US", "C Spire-US": the country is shown apart.
    if iso:
        name = re.sub(r"\s*-\s*" + iso + r"$", "", name, flags=re.I)
    return name.strip()


def main():
    if len(sys.argv) == 3:
        carrier_text = open(sys.argv[1], encoding="utf-8").read()
        mcc_text = open(sys.argv[2], encoding="utf-8").read()
    else:
        carrier_text, mcc_text = fetch(CARRIERS), fetch(MCC_TABLE)
    version = re.search(r"^version: (\d+)", carrier_text, re.M)
    iso_of = countries(mcc_text)
    owner, others = {}, collections.defaultdict(collections.Counter)
    for cid, name, codes, whole in carriers(carrier_text):
        for code in codes:
            if not 5 <= len(code) <= 6:
                continue
            if whole:
                if code not in owner or cid < owner[code][0]:
                    owner[code] = (cid, name)
            else:
                others[code][name] += 1
    names = {code: name for code, (_, name) in owner.items()}
    for code, counted in others.items():
        names.setdefault(code, counted.most_common(1)[0][0])
    names.update(FIXES)
    lines = ["# MCC → ISO 3166 country; MCC+MNC → network. Android Open Source Project data (Apache 2.0), carrier list version "
             + (version.group(1) if version else "?") + f"; {len(FIXES)} names replaced by tools/plmn_list.py."]
    lines += [f"{mcc:03d}\t{iso}" for mcc, iso in sorted(iso_of.items())]
    for code in sorted(names, key=lambda c: (int(c[:3]), int(c[3:]), len(c))):
        name = clean(names[code], iso_of.get(int(code[:3])))
        if name and "\t" not in name:
            lines.append(f"{code}\t{name}")
    with open(OUT, "w", encoding="utf-8") as out:
        out.write("\n".join(lines) + "\n")
    print(f"{OUT}: {len(iso_of)} countries, {len(names)} networks, {os.path.getsize(OUT)} bytes")


if __name__ == "__main__":
    main()
