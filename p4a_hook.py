"""Krok budowania APK: dopisuje do manifestu wejście dla Jarvisa (LeoxJarvis)."""
from pathlib import Path

PROVIDER = """
        <provider android:name="pl.leox.media.LeoxJarvis"
                  android:authorities="pl.leox.leoxplayer.jarvis"
                  android:process=":jarvis"
                  android:exported="true" />
        """
QUERIES = '\n    <queries><package android:name="pl.jarvis.app" /></queries>\n'


def after_apk_build(toolchain):
    f = Path("src/main/AndroidManifest.xml")            # katalog roboczy: dystrybucja p4a
    s = f.read_text(encoding="utf-8")
    if "LeoxJarvis" in s:
        return
    i, j = s.rindex("</application>"), s.rindex("</manifest>")
    f.write_text(s[:i] + PROVIDER + s[i:j] + QUERIES + s[j:], encoding="utf-8")
    print("Manifest: dodano wejście dla Jarvisa")
