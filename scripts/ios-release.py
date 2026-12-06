#!/usr/bin/env python3
"""Build a local iOS release for personal signing with AltStore Classic."""
import argparse
import hashlib
import json
from datetime import date
from pathlib import Path
import plistlib
import re
import shutil
import stat
import subprocess
import tempfile
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "ios/build"
SITE = "https://jean-voila.github.io/Messenfeur"
REPO = "https://github.com/jean-voila/Messenfeur"
BUNDLE_ID = "fr.messenfeur"
VERSION = re.compile(r"[0-9]+\.[0-9]+\.[0-9]+")


def run(*command):
    subprocess.run(command, cwd=ROOT, check=True)


def output(*command):
    return subprocess.check_output(command, cwd=ROOT, text=True)


def update_source(entry, privacy):
    source_file = ROOT / "docs/ios/altstore.json"
    if source_file.exists():
        source = json.loads(source_file.read_text())
    else:
        source = {
            "name": "Messenfeur",
            "subtitle": "Messenfeur for iPhone and iPad",
            "website": f"{SITE}/ios/",
            "iconURL": f"{SITE}/assets/img/icon.png",
            "tintColor": "#3437E0",
            "apps": [{
                "name": "Messenfeur",
                "bundleIdentifier": BUNDLE_ID,
                "developerName": "Messenfeur contributors",
                "subtitle": "Early iOS preview",
                "localizedDescription": (
                    "Explore the native conversation interface and local spaces, with experimental "
                    "account setup for Signal, Instagram, Messenger and WhatsApp."
                ),
                "iconURL": f"{SITE}/assets/img/icon.png",
                "category": "social",
                "appPermissions": {"entitlements": [], "privacy": {}},
                "versions": [],
            }],
            "news": [],
        }

    app, = source["apps"]
    if app["bundleIdentifier"] != BUNDLE_ID:
        raise ValueError("AltStore source bundle identifier does not match the app")
    app["appPermissions"]["privacy"] = privacy
    current = app["versions"]
    older = [version for version in current if version["version"] != entry["version"]]
    if older:
        previous = older[0]
        if (tuple(map(int, entry["version"].split("."))) <= tuple(map(int, previous["version"].split(".")))
                or int(entry["buildVersion"]) <= int(previous["buildVersion"])):
            raise ValueError("Increase both the iOS version and build number for a new release")
    app["versions"] = [entry, *older]
    return json.dumps(source, indent=2, ensure_ascii=False) + "\n"


def verify_ipa(path, plist_name, info):
    with ZipFile(path) as archive:
        corrupt = archive.testzip()
        if corrupt:
            raise ValueError(f"Corrupt IPA member: {corrupt}")
        if plistlib.loads(archive.read(plist_name)) != info:
            raise ValueError("Packaged Info.plist differs from the built app")
        executable_name = str(Path(plist_name).with_name(info["CFBundleExecutable"]))
        executable = archive.getinfo(executable_name)
        if not (executable.external_attr >> 16) & stat.S_IXUSR:
            raise ValueError("Packaged application binary is not executable")
        for name in archive.namelist():
            if not name.startswith("Payload/") or Path(name).name in {
                "embedded.mobileprovision", "_CodeSignature", "CodeResources"
            }:
                raise ValueError(f"Unexpected IPA member: {name}")


def verify_release(version):
    if not VERSION.fullmatch(version):
        raise ValueError(f"Invalid iOS version: {version}")
    tag = f"ios-v{version}"
    stage = BUILD / "release" / tag
    filename = f"Messenfeur-iOS-{version}.ipa"
    catalog = (stage / "altstore.json").read_bytes()
    if catalog != (ROOT / "docs/ios/altstore.json").read_bytes():
        raise ValueError("The staged and website catalogs differ")
    app = json.loads(catalog)["apps"][0]
    entry = app["versions"][0]
    ipa = stage / filename
    with ZipFile(ipa) as archive:
        info = plistlib.loads(archive.read("Payload/Messenfeur.app/Info.plist"))
    privacy = {key: value for key, value in info.items() if key.endswith("UsageDescription")}
    if app["appPermissions"]["privacy"] != privacy:
        raise ValueError("The catalog privacy permissions do not match the IPA")
    digest = hashlib.sha256(ipa.read_bytes()).hexdigest()
    expected_url = f"{REPO}/releases/download/{tag}/{filename}"
    if (entry["version"], entry["downloadURL"], entry["size"], entry["sha256"]) != (
        version, expected_url, ipa.stat().st_size, digest
    ):
        raise ValueError("The catalog does not match the staged IPA")
    if (stage / f"{filename}.sha256").read_text() != f"{digest}  {filename}\n":
        raise ValueError("The staged checksum does not match the IPA")
    if digest not in (stage / "notes.md").read_text(encoding="utf-8"):
        raise ValueError("The release notes do not contain the staged checksum")
    print(f"Verified {ipa.name} and its catalog, checksum, and release notes.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--date", type=date.fromisoformat, default=date.today(),
                        help="version date (YYYY-MM-DD, defaults to today)")
    parser.add_argument("--verify", metavar="VERSION", help="verify the staged release without rebuilding")
    args = parser.parse_args()
    if args.verify:
        verify_release(args.verify)
        return

    run(str(ROOT / "scripts/ios.sh"), "device", "Release")

    app = BUILD / "DerivedData/Build/Products/Release-iphoneos/Messenfeur.app"
    info = plistlib.loads((app / "Info.plist").read_bytes())
    version = info["CFBundleShortVersionString"]
    build = info["CFBundleVersion"]
    minimum = info["MinimumOSVersion"]
    if not VERSION.fullmatch(version) or not re.fullmatch(r"[1-9][0-9]*", build):
        raise ValueError(f"Invalid iOS version or build number: {version} ({build})")
    if info["CFBundleIdentifier"] != BUNDLE_ID or info["CFBundleSupportedPlatforms"] != ["iPhoneOS"]:
        raise ValueError("Expected the Messenfeur app built for physical iOS devices")
    if sorted(info["UIDeviceFamily"]) != [1, 2] or minimum != "26.0":
        raise ValueError("The package does not match the guide's iPhone and iPad requirements")
    privacy = {key: value for key, value in info.items() if key.endswith("UsageDescription")}

    executable = app / info["CFBundleExecutable"]
    if output("xcrun", "lipo", "-archs", executable).strip() != "arm64":
        raise ValueError("Expected an arm64 iOS executable")
    load_commands = output("xcrun", "vtool", "-show-build", executable)
    if not re.search(r"^\s*platform IOS$", load_commands, re.MULTILINE):
        raise ValueError("The application executable is not a device build")

    tag = f"ios-v{version}"
    filename = f"Messenfeur-iOS-{version}.ipa"
    destination = BUILD / "release" / tag
    destination.parent.mkdir(parents=True, exist_ok=True)
    release_notes = (ROOT / "ios/release-notes.md").read_text(encoding="utf-8").strip()

    with tempfile.TemporaryDirectory(prefix="ios-release-", dir=destination.parent) as temp:
        work = Path(temp)
        payload = work / "Payload"
        payload.mkdir()
        staged_app = payload / app.name
        run("/usr/bin/ditto", "--norsrc", app, staged_app)
        # Device binaries may carry an ad-hoc linker signature. The installer signs the IPA.
        binaries = [staged_app / executable.name]
        binaries += [framework / framework.stem for framework in (staged_app / "Frameworks").glob("*.framework")]
        for binary in binaries:
            if "LC_CODE_SIGNATURE" in output("xcrun", "otool", "-l", binary):
                run("/usr/bin/codesign", "--remove-signature", binary)

        artifacts = work / tag
        artifacts.mkdir()
        ipa = artifacts / filename
        run("/usr/bin/ditto", "-c", "-k", "--norsrc", "--keepParent", payload, ipa)
        verify_ipa(ipa, f"Payload/{app.name}/Info.plist", info)
        digest = hashlib.sha256(ipa.read_bytes()).hexdigest()
        (artifacts / f"{filename}.sha256").write_text(f"{digest}  {filename}\n")
        source_entry = {
            "version": version,
            "buildVersion": build,
            "date": args.date.isoformat(),
            "localizedDescription": release_notes,
            "downloadURL": f"{REPO}/releases/download/{tag}/{filename}",
            "size": ipa.stat().st_size,
            "sha256": digest,
            "minOSVersion": minimum,
        }
        (artifacts / "altstore.json").write_text(update_source(source_entry, privacy), encoding="utf-8")
        (artifacts / "notes.md").write_text(
            f"{release_notes}\n\n"
            f"[Install with AltStore Classic]({SITE}/ios/) · [Guide en français]({SITE}/ios/fr/)\n\n"
            f"Requires iOS or iPadOS {minimum} or later. A free Apple Account can sign the IPA for seven days. "
            "Refresh it in AltStore before it expires.\n\n"
            f"SHA-256 for `{filename}`\n\n`{digest}`\n",
            encoding="utf-8",
        )
        destination.mkdir(exist_ok=True)
        for artifact in artifacts.iterdir():
            shutil.move(artifact, destination / artifact.name)

    print(destination)


if __name__ == "__main__":
    main()
