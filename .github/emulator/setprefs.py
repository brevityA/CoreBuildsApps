"""Sets keys in a SharedPreferences XML file pulled off the emulator.

Usage: setprefs.py FILE key=type:value ...   (type is string, int or boolean)
An empty or missing file starts a new <map>. Prints what each key now holds.
"""
import os
import sys
import xml.etree.ElementTree as ET

path = sys.argv[1]
if os.path.exists(path) and os.path.getsize(path) > 0:
    tree = ET.parse(path)
else:
    tree = ET.ElementTree(ET.Element("map"))
root = tree.getroot()
for arg in sys.argv[2:]:
    key, typed = arg.split("=", 1)
    kind, value = typed.split(":", 1)
    for el in [e for e in root if e.get("name") == key]:
        root.remove(el)
    el = ET.SubElement(root, kind, name=key)
    if kind == "string":
        el.text = value
    else:
        el.set("value", value)
    print(f"{key} = {value} ({kind})")
tree.write(path, encoding="utf-8", xml_declaration=True)
