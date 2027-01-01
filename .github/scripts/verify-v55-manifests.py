"""Verify installed identity, non-debug status and Android component/permission continuity."""
import sys
import xml.etree.ElementTree as ET

ANDROID = "{http://schemas.android.com/apk/res/android}"
old, new = (ET.parse(p).getroot() for p in sys.argv[1:])
def a(e, name, default=None):
    return e.get(ANDROID+name, default)

assert old.get("package") == new.get("package") == "com.luncher.launcher.shield"
assert a(old, "versionCode") == "1000054" and a(new,"versionCode") == "1000055"
assert a(old,"versionName") == "1.0.54" and a(new,"versionName") == "1.0.55"
assert a(old.find("application"),"debuggable","false") == "false"
assert a(new.find("application"),"debuggable","false") == "false"

def declarations(root):
    return sorted((e.tag, tuple(sorted(e.attrib.items()))) for e in root
                  if e.tag.startswith("uses-permission") or e.tag in {"permission","uses-feature","uses-sdk"})
before=set(declarations(old))
after=set(declarations(new))
added=after-before
expected={("uses-permission",((ANDROID+"name","android.permission.RECORD_AUDIO"),)),("uses-permission",((ANDROID+"name","android.permission.MODIFY_AUDIO_SETTINGS"),)),("uses-feature",((ANDROID+"name","android.hardware.microphone"),(ANDROID+"required","false")))}
assert before-after==set() and added==expected, f"Unexpected manifest permission changes: {added}"

def filters(e):
    return sorted(tuple(sorted((child.tag,tuple(sorted(child.attrib.items()))) for child in filt))
                  for filt in e.findall("intent-filter"))

def components(root):
    keys = ("exported","permission","readPermission","writePermission","authorities","process",
            "directBootAware","multiprocess","grantUriPermissions")
    result = {}
    for e in root.find("application"):
        if e.tag not in {"activity","activity-alias","service","provider","receiver"}:
            continue
        result[(e.tag,a(e,"name"))] = (tuple(a(e,k) for k in keys),filters(e))
    return result
o,n=components(old),components(new)
assert o == n, f"Component/permission/authority/intent-filter changed: {o.keys() ^ n.keys()}"
assert any(k[0]=="provider" and "shizuku" in str(v).lower() for k,v in n.items())
assert any(k[0]=="provider" and "bridge.received" in str(v).lower() for k,v in n.items())
assert any("SmartHomeHotkeyService" in k[1] for k in n)
print(f"Manifest continuity verified: {len(n)} components; only approved optional Visualizer permissions added; same features, authorities and intent filters; production debuggable=false.")
