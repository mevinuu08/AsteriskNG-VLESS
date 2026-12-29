#!/usr/bin/env python3
# Copyright 2026, AsteriskNG contributors
# SPDX-License-Identifier: GPL-3.0
"""Builds the desktop downloads for Windows, macOS and Linux on one computer.

Run `./gradlew :desktop:stage` first. Needs jlink from JDK 25, plus Pillow and lief from
requirements.txt. Every download is checked against the checksum written here.
"""

import argparse
import hashlib
import io
import os
import plistlib
import shutil
import subprocess
import tarfile
import urllib.request
import zipfile
from pathlib import Path

NAME = "AsteriskNG"
PACKAGE = "org.asterisk.zcc.ang"
XRAY = "v26.12.22"
JAVA = "25.0.5.1_2"
MODULES = (
    "java.base,java.desktop,java.instrument,java.logging,java.management,java.naming,"
    "java.prefs,jdk.accessibility,jdk.crypto.ec,jdk.unsupported"
)
MAC_ALLOW = ("allow-jit", "allow-unsigned-executable-memory", "disable-library-validation")
XRAY_URL = f"https://github.com/XTLS/Xray-core/releases/download/{XRAY}/"
JAVA_URL = "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/"
# target: (Xray file, sha256, Java modules file, sha256, drawing library, JNA folder)
TARGETS = {
    "windows-x64": (
        "Xray-windows-64.zip", "911102b2e68f91e38c44a54081657c25c586a1f4119a809b68e24c2e382a369d",
        f"OpenJDK25U-jmods_x64_windows_hotspot_{JAVA}.zip",
        "27262773630249d4173336a35dd8c10636f18a167a648b1dede6380c07d0f39e",
        "skiko-windows-x64.dll", "win32-x86-64",
    ),
    "macos-x64": (
        "Xray-macos-64.zip", "feb840618e02b5df981a920f19b00222c5ff939dfde8e56ac2f7b2cf5a91e6da",
        f"OpenJDK25U-jmods_x64_mac_hotspot_{JAVA}.tar.gz",
        "e6bed093f82af7f89f010e2845a7ebb12659cd795495be342a546eccf157d3b8",
        "libskiko-macos-x64.dylib", "darwin-x86-64",
    ),
    "macos-arm64": (
        "Xray-macos-arm64-v8a.zip", "c3557df4142391c5d10e9f05ef35bd7ed5ea0bb6e6d847eeb03ec350db2f130d",
        f"OpenJDK25U-jmods_aarch64_mac_hotspot_{JAVA}.tar.gz",
        "a0ed7960eb9c59bdbebfdb11597760ef76de4a2ac45487fa9cbeabf58ebe4e1a",
        "libskiko-macos-arm64.dylib", "darwin-aarch64",
    ),
    "linux-x64": (
        "Xray-linux-64.zip", "70d9c5eaee8950b117c1a00ee118ae1e65d3bfd4217c7447a4b37b0cb9d7d34e",
        f"OpenJDK25U-jmods_x64_linux_hotspot_{JAVA}.tar.gz",
        "dc3ddb2debedd571473622a77e847dc6627959e7031f0a8ff17ad88b8f4f7f20",
        "libskiko-linux-x64.so", "linux-x86-64",
    ),
    "linux-arm64": (
        "Xray-linux-arm64-v8a.zip", "8285bb6947cd549abdee391ec022860bdf1230a410b4fc57bd2ecbedbe9c4bd6",
        f"OpenJDK25U-jmods_aarch64_linux_hotspot_{JAVA}.tar.gz",
        "f82ed3990f3921f04936727c65943f4ee76a9aefca246d49e9fe9990f1187f41",
        "libskiko-linux-arm64.so", "linux-aarch64",
    ),
}


def fetch(url, checksum, cache):
    path = cache / url.rsplit("/", 1)[1]
    if not path.exists():
        print(f"  downloading {path.name}")
        partial = path.with_suffix(".part")
        with urllib.request.urlopen(url) as response, partial.open("wb") as out:
            shutil.copyfileobj(response, out)
        partial.rename(path)
    with path.open("rb") as file:
        found = hashlib.file_digest(file, "sha256").hexdigest()
    if found != checksum:
        path.unlink()
        raise SystemExit(f"{path.name} does not match its checksum")
    return path


def unpack(archive, folder):
    shutil.rmtree(folder, ignore_errors=True)
    folder.mkdir(parents=True)
    if archive.suffix == ".zip":
        with zipfile.ZipFile(archive) as source:
            source.extractall(folder)
    else:
        with tarfile.open(archive) as source:
            source.extractall(folder, filter="data")
    return folder


def copy_jars(stage, target, app):
    """Leaves out the native files of other systems, which would add 80 MB."""
    skiko, jna = TARGETS[target][4:]
    names = []
    for jar in sorted(stage.glob("*.jar")):
        names.append(jar.name)
        is_skiko, is_jna = "skiko-awt-runtime" in jar.name, ".jna-5" in jar.name
        if not (is_skiko or is_jna):
            shutil.copy(jar, app / jar.name)
            continue
        with zipfile.ZipFile(jar) as source, zipfile.ZipFile(app / jar.name, "w", zipfile.ZIP_DEFLATED) as out:
            for entry in source.namelist():
                base = entry.rsplit("/", 1)[-1]
                if is_skiko and base in (skiko, "icudtl.dat") or is_jna and entry.startswith(f"com/sun/jna/{jna}/lib") \
                        or is_jna and entry.startswith(f"com/sun/jna/{jna}/jni"):
                    # Kept as plain files, so nothing has to be unpacked into a temporary folder.
                    (app / base).write_bytes(source.read(entry))
                elif not base.endswith((".so", ".dll", ".dylib", ".jnilib", ".a", ".sha256")) and base != "icudtl.dat":
                    out.writestr(source.getinfo(entry), source.read(entry))
    return names


def write_config(path, jars, version):
    lines = ["[Application]", "app.mainclass=desktop.MainKt"]
    lines += [f"app.classpath=$APPDIR/{jar}" for jar in jars]
    lines += ["", "[JavaOptions]"]
    lines += [
        f"java-options={option}"
        for option in (
            f"-Djpackage.app-version={version}",
            "-Dskiko.library.path=$APPDIR",
            "-Djna.boot.library.path=$APPDIR",
            "-Djna.nounpack=true",
            "--enable-native-access=ALL-UNNAMED",
            "-XX:+UseSerialGC",
            "-XX:TieredStopAtLevel=1",
            "-Xmx256m",
        )
    ]
    path.write_text("\n".join(lines) + "\n")


def launcher_files(jmods):
    prefix = "classes/jdk/jpackage/internal/resources/"
    data = (jmods / "jdk.jpackage.jmod").read_bytes()
    # A jmod is a zip file after a four-byte header.
    with zipfile.ZipFile(io.BytesIO(data[4:])) as source:
        return {name.removeprefix(prefix): source.read(name) for name in source.namelist() if name.startswith(prefix)}


def write_program(path, content):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content)
    path.chmod(0o755)


def build(target, stage, version, cache, work, out, icon, licence, signer):
    print(target)
    xray_name, xray_sum, java_name, java_sum = TARGETS[target][:4]
    system = target.split("-")[0]
    java = unpack(fetch(JAVA_URL + java_name, java_sum, cache), work / target / "java")
    jmods = next(java.rglob("java.base.jmod")).parent
    xray_source = unpack(fetch(XRAY_URL + xray_name, xray_sum, cache), work / target / "xray")
    launchers = launcher_files(jmods)

    image = work / target / "image"
    shutil.rmtree(image, ignore_errors=True)
    if system == "macos":
        root = image / f"{NAME}.app" / "Contents"
        app, runtime, resources = root / "app", root / "runtime/Contents/Home", root / "Resources"
    elif system == "windows":
        root = image / NAME
        app, runtime, resources = root / "app", root / "runtime", root
    else:
        root = image / NAME
        app, runtime, resources = root / "lib/app", root / "lib/runtime", root / "lib"
    app.mkdir(parents=True)
    resources.mkdir(parents=True, exist_ok=True)
    runtime.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        ["jlink", "--module-path", jmods, "--add-modules", MODULES, "--output", runtime,
         "--strip-java-debug-attributes", "--no-header-files", "--no-man-pages", "--compress", "zip-6"],
        check=True,
    )
    jars = copy_jars(stage, target, app)
    write_config(app / f"{NAME}.cfg", jars, version)
    shutil.copy(licence, resources / "LICENSE.txt")

    xray = app / "xray"
    xray.mkdir()
    program = "xray.exe" if system == "windows" else "xray"
    for name in (program, "geoip.dat", "geosite.dat", "LICENSE"):
        shutil.copy(xray_source / name, xray / name)
    (xray / program).chmod(0o755)

    out.mkdir(parents=True, exist_ok=True)
    base = f"{NAME}_{version}-{target}"
    if system == "windows":
        exe = root / f"{NAME}.exe"
        write_program(exe, launchers["jpackageapplauncherw.exe"])
        set_windows_icon(exe, icon, work / target / "icon.ico")
        write_zip(image, out / f"{base}.zip")
    elif system == "macos":
        write_program(root / "MacOS" / NAME, launchers["jpackageapplauncher"])
        finish_mac(root, runtime, icon, version, signer, work / target)
        write_zip(image, out / f"{base}.zip")
    else:
        write_program(root / "bin" / NAME, launchers["jpackageapplauncher"])
        write_program(root / "lib/libapplauncher.so", launchers["libjpackageapplauncheraux.so"])
        shutil.copy(icon, root / f"lib/{NAME}.png")
        with tarfile.open(out / f"{base}.tar.gz", "w:gz") as archive:
            archive.add(root, NAME, filter=as_root)
        write_deb(root, target, version, icon, work / target / "deb", out / f"{base}.deb")


def as_root(info):
    info.uid = info.gid = 0
    info.uname = info.gname = "root"
    return info


def set_windows_icon(exe, icon, ico_path):
    """Adds the icon images and the table that lists them, as described in the PE format."""
    import lief
    from PIL import Image

    Image.open(icon).save(ico_path, sizes=[(n, n) for n in (16, 24, 32, 48, 64, 128, 256)])
    ico = ico_path.read_bytes()
    images, table = [], bytearray(ico[:6])
    for index in range(int.from_bytes(ico[4:6], "little")):
        entry = ico[6 + index * 16: 22 + index * 16]
        size, offset = int.from_bytes(entry[8:12], "little"), int.from_bytes(entry[12:16], "little")
        images.append(ico[offset: offset + size])
        table += entry[:12] + (index + 1).to_bytes(2, "little")

    def group(kind, contents):
        folder = lief.PE.ResourceDirectory(kind.value)
        for number, content in enumerate(contents, start=1):
            item = lief.PE.ResourceDirectory(number)
            data = lief.PE.ResourceData(list(content))
            data.id = 1033
            item.add_child(data)
            folder.add_child(item)
        return folder

    binary = lief.PE.parse(str(exe))
    kinds = lief.PE.ResourcesManager.TYPE
    # Windows looks these up by halving, so they have to be in order.
    tree = lief.PE.ResourceDirectory(0)
    added = [group(kinds.ICON, images), group(kinds.GROUP_ICON, [table])]
    for child in sorted([*added, *binary.resources.childs], key=lambda node: node.id):
        tree.add_child(child)
    binary.set_resources(tree)
    config = lief.PE.Builder.config_t()
    config.resources = True
    binary.write(str(exe), config)


def finish_mac(root, runtime, icon, version, signer, work):
    from PIL import Image

    Image.open(icon).resize((1024, 1024), Image.LANCZOS).save(root / f"Resources/{NAME}.icns")
    (root / "PkgInfo").write_text("APPL????")
    common = {"CFBundleVersion": version, "CFBundleShortVersionString": version, "CFBundleInfoDictionaryVersion": "6.0"}
    with (root / "Info.plist").open("wb") as file:
        plistlib.dump(
            common | {
                "CFBundleExecutable": NAME, "CFBundleIconFile": f"{NAME}.icns", "CFBundleIdentifier": PACKAGE,
                "CFBundleName": NAME, "CFBundlePackageType": "APPL", "LSMinimumSystemVersion": "12.0",
                "LSApplicationCategoryType": "public.app-category.utilities", "NSHighResolutionCapable": True,
                "NSSupportsAutomaticGraphicsSwitching": True,
            },
            file,
        )
    # The launcher expects the runtime to look like an installed Java.
    contents = runtime.parent
    (contents / "MacOS").mkdir()
    shutil.copy(runtime / "lib/libjli.dylib", contents / "MacOS/libjli.dylib")
    with (contents / "Info.plist").open("wb") as file:
        plistlib.dump(
            common | {
                "CFBundleExecutable": "libjli.dylib", "CFBundleIdentifier": f"{PACKAGE}.runtime",
                "CFBundleName": f"{NAME} Java", "CFBundlePackageType": "BNDL",
            },
            file,
        )
    # An ad-hoc signature names no developer. Macs with Apple chips refuse to run code without one.
    # Java's launcher asks for Apple's strict mode, which blocks Java unless these are allowed.
    allowed = work / "entitlements.plist"
    with allowed.open("wb") as file:
        plistlib.dump({f"com.apple.security.cs.{name}": True for name in MAC_ALLOW}, file)
    subprocess.run(
        [signer, "sign", "--entitlements-xml-file", allowed, root.parent],
        check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )


def write_zip(folder, path):
    path.unlink(missing_ok=True)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
        for item in sorted(folder.rglob("*")):
            name = item.relative_to(folder).as_posix()
            if item.is_symlink():
                info = zipfile.ZipInfo(name)
                info.create_system = 3
                info.external_attr = 0o120777 << 16
                archive.writestr(info, os.readlink(item))
            elif item.is_file():
                archive.write(item, name)


def write_deb(root, target, version, icon, folder, path):
    from PIL import Image

    shutil.rmtree(folder, ignore_errors=True)
    shutil.copytree(root, folder / "opt/asteriskng", symlinks=True)
    (folder / "usr/bin").mkdir(parents=True)
    (folder / "usr/bin/asteriskng").symlink_to(f"/opt/asteriskng/bin/{NAME}")
    icons = folder / "usr/share/icons/hicolor/256x256/apps"
    icons.mkdir(parents=True)
    Image.open(icon).resize((256, 256), Image.LANCZOS).save(icons / "asteriskng.png")
    entry = folder / "usr/share/applications/asteriskng.desktop"
    entry.parent.mkdir(parents=True)
    entry.write_text(
        f"[Desktop Entry]\nType=Application\nName={NAME}\nComment=VLESS VPN client\n"
        f"Exec=/opt/asteriskng/bin/{NAME}\nIcon=asteriskng\nCategories=Network;\nStartupWMClass=desktop-MainKt\n"
    )
    size = sum(item.stat().st_size for item in folder.rglob("*") if item.is_file()) // 1024
    control = folder / "DEBIAN/control"
    control.parent.mkdir()
    control.write_text(
        f"Package: asteriskng\nVersion: {version}\nArchitecture: {'amd64' if target.endswith('x64') else 'arm64'}\n"
        f"Maintainer: AsteriskNG contributors <noreply@github.com>\nInstalled-Size: {size}\nSection: net\n"
        "Priority: optional\nDepends: libc6, libegl1, libfontconfig1, libfreetype6, libgl1, libx11-6, libxext6, libxi6, "
        f"libxrender1, libxtst6\nDescription: VLESS VPN client\n Connects through VLESS servers using Xray.\n"
    )
    for item in [folder, *folder.rglob("*")]:
        if item.is_dir():
            item.chmod(0o755)
        elif not item.is_symlink():
            item.chmod(0o755 if item.stat().st_mode & 0o100 else 0o644)
    subprocess.run(["dpkg-deb", "--root-owner-group", "-Zxz", "--build", folder, path], check=True, stdout=subprocess.DEVNULL)


def main():
    here = Path(__file__).resolve().parent
    module, repository = here.parent, here.parent.parent
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("targets", nargs="*", default=[], help=f"any of {', '.join(TARGETS)}; all when left out")
    parser.add_argument("--stage", type=Path, default=module / "build/stage")
    parser.add_argument("--work", type=Path, default=module / "build/package")
    parser.add_argument("--out", type=Path, default=module / "build/downloads")
    parser.add_argument("--mac-signer", help="path to rcodesign, for the ad-hoc signature that Macs need")
    options = parser.parse_args()
    config = (repository / "buildSrc/src/main/kotlin/BuildConfig.kt").read_text()
    version = config.split('VERSION_NAME = "', 1)[1].split('"', 1)[0]
    if not any(options.stage.glob("desktop*.jar")):
        raise SystemExit("Run ./gradlew :desktop:stage first")
    targets = options.targets or list(TARGETS)
    unknown = set(targets) - set(TARGETS)
    if unknown:
        raise SystemExit(f"Unknown target: {', '.join(unknown)}")
    if any(target.startswith("macos") for target in targets) and not options.mac_signer:
        raise SystemExit("Mac builds need --mac-signer")
    cache = options.work / "cache"
    cache.mkdir(parents=True, exist_ok=True)
    for target in targets:
        build(target, options.stage, version, cache, options.work, options.out,
              module / "src/main/resources/icon.png", repository / "LICENSE", options.mac_signer)
    for path in sorted(options.out.iterdir()):
        print(f"{path.stat().st_size / 1e6:7.1f} MB  {path.name}")


if __name__ == "__main__":
    main()
