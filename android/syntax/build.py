"""Build the isolated Tree-sitter reader using the grammar pins from patchtree."""
from pathlib import Path
import concurrent.futures
import hashlib
import json
import os
import platform
import shutil
import subprocess
import sys
import tarfile

here = Path(__file__).resolve().parent
build = here.parent / "build" / "syntax"
build.mkdir(parents=True, exist_ok=True)
shared = here.parent.parent / "shared"
pins = shared / "grammars" / "sources.json"
manifest = json.loads(pins.read_text())


def download(name, url, sha):
    target = build / name
    if not target.exists() or hashlib.sha256(target.read_bytes()).hexdigest() != sha:
        subprocess.run(["curl", "--retry", "3", "-fsSL", url, "-o", target], check=True)
    if hashlib.sha256(target.read_bytes()).hexdigest() != sha:
        raise ValueError(f"{name} checksum mismatch")
    return target


def source(name):
    if name == "runtime":
        archive = download(name + ".tgz", "https://github.com/tree-sitter/tree-sitter/archive/v0.26.11.tar.gz",
                           "1bab01ed21464f3272665b9c60e39ee79f68da1333e80b23f2c9356569d06971")
    else:
        item = manifest[name]
        archive = download(name + ".tgz", item["url"], item["sha"])
        if hashlib.sha256((shared / "queries" / (name+".scm")).read_bytes()).hexdigest() != item["query_sha"]:
            raise ValueError(f"{name} query checksum mismatch")
    dest = build / name
    if not (dest / ".ready").exists() or dest.stat().st_mtime < archive.stat().st_mtime:
        shutil.rmtree(dest, ignore_errors=True)
        with tarfile.open(archive) as tar:
            tar.extractall(dest, filter="data")
        (dest / ".ready").touch()
    return next(entry for entry in dest.iterdir() if entry.is_dir())


with concurrent.futures.ThreadPoolExecutor(5) as pool:
    jobs = {k: pool.submit(source,k) for k in ["runtime",*manifest]}
    roots = {k:v.result() for k,v in jobs.items()}
if "fetch" in sys.argv:
    sys.exit()

host = "host" in sys.argv
base = build / ("desktop" if host else "android")
base.mkdir(exist_ok=True)
includes = roots["runtime"] / "lib"
flags = ["-std=gnu11", "-Wno-trigraphs", "-fsigned-char", "-DNDEBUG", "-D_GNU_SOURCE", "-fPIE", "-fvisibility=hidden",
         "-I", str(includes / "include"), "-I", str(includes / "src"), "-I",str(base)]
link = []
if host:
    cc = ["cc"]
    out = base / "highlight"
else:
    ndk = Path(os.environ.get("ANDROID_NDK_HOME", os.environ.get("ANDROID_HOME","")+"/ndk/27.2.12479018"))
    toolchain = next((ndk / "toolchains/llvm/prebuilt").iterdir())
    sysroot = toolchain / "sysroot"
    cc = [str(toolchain/"bin/aarch64-linux-android26-clang")]
    if platform.machine() == "aarch64" and platform.system()=="Linux":
        cc = ["clang", "--target=aarch64-linux-android26", "--sysroot="+str(sysroot), "-mno-outline-atomics"]
        crt = sysroot / "usr/lib/aarch64-linux-android/26"
        rt = next(toolchain.glob("lib/clang/*/lib/linux/libclang_rt.builtins-aarch64-android.a"))
        link = ["-fuse-ld=bfd", "-nostdlib", str(crt/"crtbegin_dynamic.o"),str(rt), "-lc","-lm","-ldl",str(crt/"crtend_android.o")]
    link += ["-Wl,-z,max-page-size=16384", "-Wl,-z,now", "-Wl,-z,relro"]
    out = build / "jni/arm64-v8a/libpatchtree_syntax.so"
    out.parent.mkdir(exist_ok=True,parents=True)

tables = []
files = [(includes/"src/lib.c","runtime")]
declarations = []
for name,item in manifest.items():
    src = roots[name]/item["folder"]/"src"
    files.append((src/"parser.c",name))
    if (src/"scanner.c").exists():
        files.append((src/"scanner.c",name+"-scanner"))
    symbol = "tree_sitter_"+("tsx" if name=="typescript" else name)
    declarations.append(f"const TSLanguage *{symbol}(void);")
    parts = {"cpp":["c","cpp"],"typescript":["javascript","typescript"]}.get(name,[name])
    query = "\n".join((shared/"queries"/(p+".scm")).read_text() for p in parts)
    tables.append('{"%s",%s,%s},'%(name,symbol,json.dumps(query,ensure_ascii=False)))
(base/"languages.h").write_text("\n".join(declarations+["static const Grammar grammars[] = {"]+tables+["};"]))
files.append((here/"highlight.c","highlight"))


def compile_file(pair):
    src,name=pair
    obj=base/(name+".o")
    if name!="highlight" and obj.exists() and obj.stat().st_mtime>max(Path(__file__).stat().st_mtime,pins.stat().st_mtime):
        return obj
    subprocess.run([*cc,*flags,"-O2" if name in ("runtime","highlight") else "-O0","-I",src.parent,
                    "-c",src,"-o",obj],check=True)
    return obj


with concurrent.futures.ThreadPoolExecutor(3) as pool:
    objects=list(pool.map(compile_file,files))
subprocess.run([*cc,"-pie","-s","-o",out,*objects,*link],check=True)
if host:
    for lang in manifest:
        subprocess.run([out,lang],input=b"",check=True)
