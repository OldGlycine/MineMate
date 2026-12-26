"""Offline dedicated server staging. Run from the mateforge1201 directory."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
from zipfile import ZipFile

PROJECT = Path.cwd().resolve()
ROOT = PROJECT.parents[1]
GTO = ROOT / "GTO/.minecraft"
MC = ROOT / "MineflayerBridge/mc-server"
JAVA = ROOT / ".tooling/jdk-17/Contents/Home/bin/java"
JAVA21 = ROOT / ".tooling/jdk-21/Contents/Home/bin/java"
CACHE = ROOT / ".tooling/gradle-home/caches/forge_gradle/minecraft_repo/versions/1.20.1"
INSTALLER = ROOT / "GTO/downloads/forge-1.20.1-47.4.20-installer.jar"
JAR = PROJECT / "build/libs/mateforge-1.20.1-forge-0.2.0.jar"
HEADLESS = "-Djava.awt.headless=true"
REQUIRED = set("gtocore gtolib gtceu ldlib openpartiesandclaims curios corpse fastbench ftbteams ftbquests krypton doespotatotick".split())
# Conservative first pass. Keep shared libraries and mods with server integrations.
EXCLUDE = ("pretty rain-",) + tuple(x.lower() for x in """
AsyncParticles- BadOptimizations- Controlling- CullLessLeaves- ExtremeSoundMuffler-
Fastquit- ImmediatelyFast- MouseTweaks-
YeetusExperimentus- advancementnomore- armorpointspp- calculatoroverlay- chloride-
clienttweaks- defaultoptions- embeddium- emitrades- fancymenu_ flerovium- flickerfix-
gpumemleakfix- invtweaks- jecharacters- modelfix- moremorelang- nolijium-
oculus- xaerominimap- xaeroworldmap-
""".split())


def artifact(coord):
    parts, sep, ext = coord.partition("@")
    group, name, version, *classifier = parts.split(":")
    return Path(group.replace(".", "/"), name, version,
                "-".join([name, version, *classifier]) + "." + (ext if sep else "jar"))


def verify(file, expected):
    if hashlib.sha1(file.read_bytes()).hexdigest() != expected.strip("'"):
        raise ValueError("Cache hash mismatch: " + str(file))


def prepare(run, dry):
    source = GTO / "libraries"
    libs = run / "libraries"
    bundle = MC / "server.jar"
    downloads = json.loads((CACHE / "version.json").read_text())["downloads"]
    verify(bundle, downloads["server"]["sha1"])
    verify(CACHE / "server_mappings.txt", downloads["server_mappings"]["sha1"])
    with ZipFile(INSTALLER) as z:
        profile = json.loads(z.read("install_profile.json"))
        args = z.read("data/unix_args.txt")
        patch = z.read("data/server.lzma")
    data = {k:v["server"] for k,v in profile["data"].items()}
    data.update(MINECRAFT_JAR=str(bundle), ROOT=str(run), BINPATCH=str(run/"server.lzma"), SIDE="server")

    def expand(arg):
        arg = re.sub(r"\{(\w+)\}", lambda m: data[m[1]], arg)
        if arg.startswith("["):
            return str(libs / artifact(arg[1:-1]))
        return arg.strip("'")

    if not dry:
        if not libs.exists():
            shutil.copytree(source, libs, ignore=shutil.ignore_patterns("*-mappings-merged.txt", "*-client.jar"))
        (run/"unix_args.txt").write_bytes(args)
        (run/"server.lzma").write_bytes(patch)
        dest = Path(expand("{MOJMAPS}"))
        dest.parent.mkdir(parents=True,exist_ok=True)
        shutil.copyfile(CACHE/"server_mappings.txt",dest)
    patched = Path(expand("{PATCHED}"))
    for proc in profile["processors"]:
        if "server" not in proc.get("sides", ["server"]):
            continue
        if proc["args"][1] in ("EXTRACT_FILES","DOWNLOAD_MOJMAPS"):
            continue
        cp = [artifact(c) for c in [proc["jar"], *proc["classpath"]]]
        for jar in cp:
            if not (source/jar).is_file():
                raise FileNotFoundError(source/jar)
        with ZipFile(source/cp[0]) as archive:
            manifest = archive.read("META-INF/MANIFEST.MF").decode().replace("\r\n ", "")
            main = re.search(r"(?m)^Main-Class: (\S+)",manifest)[1]
        params = [expand(a) for a in proc["args"]]
        if not dry and not patched.exists():
            subprocess.run([JAVA,HEADLESS,"-cp",os.pathsep.join(str(libs/j) for j in cp),
                            main,*params],cwd=run,check=True)
    if not dry:
        for key in ("MC_SLIM","MC_EXTRA","PATCHED"):
            verify(Path(expand("{"+key+"}")),data[key+"_SHA"])
        for path in re.findall(r"libraries/[^:\s]+\.jar",args.decode()):
            if not (run/path).is_file():
                raise FileNotFoundError(path)


def select(run, dry):
    mods = sorted((GTO/"base/mods").glob("*.jar"))
    excluded = [f for f in mods if f.name.lower().startswith(EXCLUDE)]
    print(f"GTO: {len(mods)-len(excluded)} selected / {len(mods)} total")
    print("\n".join(f.name for f in excluded))
    if dry:
        return
    (run/"excluded-client.txt").write_text("".join(f.name+"\n" for f in excluded))
    for folder in ("config","defaultconfigs"):
        if not (run/folder).exists():
            shutil.copytree(GTO/"base"/folder, run/folder)
    for f in mods:
        link = run/"mods"/f.name
        if link.is_symlink() and Path(os.readlink(link)) == f:
            link.unlink()
        if f not in excluded:
            link.symlink_to(f)


def check_runtime_log(run):
    log = (run/"console.log").read_text(errors="replace")
    started = re.search(r"Done \([0-9.,]+s\)!", log)
    if not started:
        raise SystemExit("Pending: missing dedicated server startup marker")
    errors = re.findall(r"(?mi)^.*(?:/(?:ERROR|FATAL)\]|Exception in thread|Uncaught exception).*$",
                        log[started.end():])
    if errors:
        raise SystemExit(f"Pending: {len(errors)} runtime error(s), inspect {run/'console.log'}")


def main():
    cli = argparse.ArgumentParser()
    cli.add_argument("pack", choices=["forge","gto"])
    cli.add_argument("mode", choices=["quick","full","p1"], default="quick", nargs="?")
    cli.add_argument("--check",action="store_true")
    options = cli.parse_args()
    run = PROJECT / ("run-" + options.pack + "-server")
    if not options.check:
        if not JAR.is_file():
            raise FileNotFoundError(JAR)
        if run.is_symlink() or (run.exists() and not (run/".mateforge-test").is_file()):
            raise ValueError("Expected an isolated test directory: "+str(run))
        run.mkdir(exist_ok=True)
        (run/".mateforge-test").touch()
        (run/"mods").mkdir(exist_ok=True)
    prepare(run,options.check)
    if options.pack=="gto":
        select(run,options.check)
    if options.check:
        print("Local processor classpaths and server inputs verified")
        return
    old = run/"mods"/"mateforge-1.20.1-forge-0.1.0.jar"
    if old.exists():
        old.replace(run/old.name)
    shutil.copy2(JAR,run/"mods"/JAR.name)
    shutil.copyfile(MC/"eula.txt",run/"eula.txt")
    (run/"server.properties").write_text(
        "server-ip=127.0.0.1\nserver-port=25565\nonline-mode=true\nenable-rcon=false\n"
        "enable-query=false\nview-distance=4\nsimulation-distance=4\nspawn-monsters=false\n"
        "gamemode=survival\ndifficulty=normal\nlevel-seed=120147420\n")
    phase1 = options.mode == "p1"
    mode = "p1_" + options.pack if phase1 else options.mode
    expected = (8 if options.pack == "forge" else 6) if phase1 else 11
    report = run/("mateforge_phase1_report.json" if phase1 else "mateforge_phase0_report.json")
    if report.exists():
        report.replace(run/"previous-report.json")
    with (run/"console.log").open("w") as log:
        runtime_java = JAVA21 if options.pack == "gto" else JAVA
        subprocess.run([runtime_java,HEADLESS,"-Xmx8G" if options.pack=="gto" else "-Xmx3G",
                        "-Dmateforge.autoselftest="+mode,"@unix_args.txt","nogui"],
                       cwd=run,stdin=subprocess.DEVNULL,stdout=log,stderr=subprocess.STDOUT,
                       timeout=2700,check=True)
    result = json.loads(report.read_text())
    if phase1:
        check_runtime_log(run)
        if result.get("mode") != mode or result.get("sessionErrors") != 0:
            raise SystemExit(f"Pending: mode or session errors, inspect {report}")
    tests = result["tests"]
    missing = REQUIRED.difference(result["mods"]) if options.pack == "gto" else set()
    if missing or not result["cleaned"] or len(tests)!=expected or not all(v["pass"] for v in tests.values()):
        raise SystemExit(f"Pending: missing mods {sorted(missing)}, inspect {report}")
    print(f"{expected}/{expected}. Review console.log and logs/latest.log before acceptance.")


if __name__ == "__main__":
    main()
