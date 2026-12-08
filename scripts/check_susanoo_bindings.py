#!/usr/bin/env python3
"""Checks the Susanoo core's Kotlin `external fun` declarations against their JNI symbols.

The Gradle build found what a Kotlin-only compile of the activity could not: JNI entry points in
app/src/main/cpp/pk_susanoo_jni.c with no `external fun` in app/src/main/kotlin/com/pokedaisy/app/SusanooCore.kt
(or one whose name, arity or types differ), which fail only at the real build or at run time.

Usage: python3 scripts/check_susanoo_bindings.py [-v]
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
KOTLIN = ROOT / "app/src/main/kotlin/com/pokedaisy/app/SusanooCore.kt"
JNI = ROOT / "app/src/main/cpp/pk_susanoo_jni.c"

# Kotlin type -> the JNI type the entry point must take for it
TYPES = {
    "Int": "jint", "Long": "jlong", "Boolean": "jboolean", "Float": "jfloat",
    "String": "jstring", "ShortArray": "jshortArray", "ByteArray": "jbyteArray",
    "IntArray": "jintArray", "LongArray": "jlongArray",
}
RETURNS = dict(TYPES, **{"Unit": "void"})


def kotlin_functions():
    text = KOTLIN.read_text()
    out = {}
    for m in re.finditer(r'external fun (\w+)\(([^)]*)\)(?:\s*:\s*([\w?]+))?', text):
        name, params, ret = m.group(1), m.group(2), m.group(3) or "Unit"
        types = []
        for p in [p.strip() for p in params.split(",") if p.strip()]:
            t = p.split(":")[-1].strip().rstrip("?")
            if t not in TYPES:
                return None, f"{name}: parameter type {t!r} is not one this check knows"
            types.append(TYPES[t])
        if ret.rstrip("?") not in RETURNS:
            return None, f"{name}: return type {ret!r} is not one this check knows"
        if name in out:
            return None, f"{name}: declared twice in Kotlin (a duplicate, the build would fail)"
        out[name] = (types, RETURNS[ret.rstrip("?")])
    return out, None


def jni_functions():
    text = JNI.read_text()
    out = {}
    for m in re.finditer(r"Java_com_pokedaisy_app_SusanooCore_(\w+)\(([^)]*)\)", text):
        name, params = m.group(1), m.group(2)
        jni = " ".join(params.split())
        after = jni[jni.find("jclass") + len("jclass"):] if "jclass" in jni else jni
        types = re.findall(r"\b(jstring|jint|jlong|jboolean|jfloat|jshortArray|jbyteArray|jintArray|jlongArray)\b", after)
        # the return type: `JNIEXPORT <type> JNICALL Java_..._<name>(`
        ret = "void"
        mret = re.search(r"JNIEXPORT\s+(j\w+)\s+JNICALL\s+" + re.escape("Java_com_pokedaisy_app_SusanooCore_" + name) + r"\(", text)
        if mret:
            ret = mret.group(1)
        out[name] = (types, ret)
    return out


def main():
    verbose = "-v" in sys.argv
    kt, problem = kotlin_functions()
    if problem:
        print("FAIL", problem, file=sys.stderr)
        return 1
    jni = jni_functions()
    problems = []
    for name, (types, ret) in sorted(kt.items()):
        if name not in jni:
            problems.append(f"{name}: declared in Kotlin, no Java_com_pokedaisy_app_SusanooCore_{name} in pk_susanoo_jni.c")
            continue
        jtypes, jret = jni[name]
        if types != jtypes:
            problems.append(f"{name}: Kotlin takes {types}, the JNI entry point takes {jtypes}")
        if ret != jret:
            problems.append(f"{name}: Kotlin returns {ret}, the JNI entry point returns {jret}")
        if verbose:
            print(f"ok   {name}({', '.join(types)}) -> {ret}")
    for name in sorted(set(jni) - set(kt)):
        problems.append(f"{name}: Java_com_pokedaisy_app_SusanooCore_{name} has no Kotlin `external fun` (the app can't call it)")
    if problems:
        print(f"{len(problems)} problem(s):", file=sys.stderr)
        for p in problems:
            print(" ", p, file=sys.stderr)
        return 1
    print(f"ok   {len(kt)} Kotlin external declarations match their JNI entry points")
    return 0


if __name__ == "__main__":
    sys.exit(main())
