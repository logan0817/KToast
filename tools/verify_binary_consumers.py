#!/usr/bin/env python3
"""对 2.0 候选 AAR 独立编译并执行 Java/Kotlin 消费者；不执行 Android 窗口。"""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def cached_jar(cache, group, artifact, version):
    matches = list((cache / group / artifact / version).glob("*/" + artifact + "-" + version + ".jar"))
    if len(matches) != 1:
        raise ValueError("需要已缓存的编译依赖：" + artifact + ":" + version)
    return matches[0]


def run(command):
    result = subprocess.run([str(item) for item in command], check=True, capture_output=True, text=True)
    return result.stdout.strip()


def verify(java_home, sdk, gradle_home):
    cache = gradle_home / "caches/modules-2/files-2.1"
    stdlib = cached_jar(cache, "org.jetbrains.kotlin", "kotlin-stdlib", "1.9.23")
    compiler = [cached_jar(cache, "org.jetbrains.kotlin", artifact, version) for artifact, version in (
        ("kotlin-compiler-embeddable", "1.9.23"), ("kotlin-stdlib", "1.9.23"),
        ("kotlin-script-runtime", "1.9.23"), ("kotlin-reflect", "1.6.10"))]
    compiler.append(cached_jar(cache, "org.jetbrains.intellij.deps", "trove4j", "1.0.20200330"))
    compiler.append(cached_jar(cache, "org.jetbrains", "annotations", "13.0"))
    android = sdk / "platforms/android-31/android.jar"
    output = ROOT / "build/reports/compatibility/binary-consumers"
    output.mkdir(parents=True, exist_ok=True)
    candidate = output / "candidate.jar"
    with ZipFile(ROOT / "library-android/build/outputs/aar/library-android-release.aar") as archive:
        candidate.write_bytes(archive.read("classes.jar"))
    folder = output / "2.0"
    folder.mkdir(exist_ok=True)
    lifecycle = folder / "lifecycle.jar"
    with ZipFile(ROOT / "library-lifecycle/build/outputs/aar/library-lifecycle-release.aar") as archive:
        lifecycle.write_bytes(archive.read("classes.jar"))
    dependencies = (candidate, lifecycle, cached_jar(cache, "androidx.lifecycle", "lifecycle-common", "2.5.1"),
                    stdlib, android)
    classpath = os.pathsep.join(map(str, dependencies))
    src = ROOT / "tools/compatibility"
    classes = folder / "classes"
    classes.mkdir(exist_ok=True)
    run([java_home / "bin/javac", "--release", "8", "-cp", classpath, "-d", classes, src / "JavaConsumer200.java"])
    run([java_home / "bin/java", "-cp", os.pathsep.join(map(str, compiler)),
         "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-jvm-target", "1.8",
         "-classpath", classpath, "-d", classes, src / "KotlinConsumer200.kt"])
    results = [run([java_home / "bin/java", "-cp", str(classes) + os.pathsep + classpath, "compatibility." + name])
               for name in ("JavaConsumer200", "KotlinConsumer200Kt")]
    if results != ["Java PASS", "Kotlin PASS"]:
        raise ValueError("消费者没有执行完成")
    report = {"candidateSha256": digest(candidate), "lifecycleSha256": digest(lifecycle),
              "results": results, "androidWindowsExecuted": False}
    (output / "result.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + chr(10))
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java-home", type=Path, required=True)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--gradle-home", type=Path, required=True)
    args = parser.parse_args()
    result = verify(args.java_home, args.sdk, args.gradle_home)
    print("2.0 independent JVM consumers:", result["results"])
