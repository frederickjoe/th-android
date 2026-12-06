#!/usr/bin/env python3
"""从 values-zh/strings.xml 生成 FallbackTexts.kt（纯 JVM 环境的中文兜底）。

用法：在项目根目录执行 `python3 tools/gen_fallback_texts.py`
修改中文资源后必须重跑，否则 FallbackTextsTest 会失败。
"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "app/src/main/res/values-zh/strings.xml"
OUT = ROOT / "app/src/main/java/com/hfq/holdem/i18n/FallbackTexts.kt"


def unescape(value: str) -> str:
    return (
        value.replace("\\n", "\n")
        .replace("\\t", "\t")
        .replace("\\'", "'")
        .replace('\\"', '"')
        .replace("\\@", "@")
        .replace("\\\\", "\\")
    )


def kesc(value: str) -> str:
    return (
        value.replace("\\", "\\\\")
        .replace('"', '\\"')
        .replace("$", "\\$")
        .replace("\n", "\\n")
        .replace("\t", "\\t")
    )


def main() -> None:
    text = SRC.read_text(encoding="utf-8")
    items = re.findall(r'<string name="([^"]+)">(.*?)</string>', text, flags=re.S)
    lines = [
        "package com.hfq.holdem.i18n",
        "",
        "import com.hfq.holdem.R",
        "",
        "/**",
        " * 纯 JVM 环境（单元测试、引擎初始化前）使用的中文兜底。",
        " * 生产环境由 MainActivity 安装 [ResTexts]，按系统/手动语言读取 strings.xml。",
        " * 本文件由 tools/gen_fallback_texts.py 从 values-zh/strings.xml 生成，改动请同步资源文件。",
        " */",
        "object FallbackTexts : Texts {",
        "    override fun str(id: Int, vararg args: Any): String {",
        "        val fmt = when (id) {",
    ]
    for name, raw in items:
        lines.append(f'            R.string.{name} -> "{kesc(unescape(raw))}"')
    lines += [
        '            else -> ""',
        "        }",
        "        return if (args.isEmpty()) fmt else String.format(fmt, *args)",
        "    }",
        "}",
    ]
    OUT.write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"wrote {OUT.relative_to(ROOT)} ({len(items)} strings)")


if __name__ == "__main__":
    main()
