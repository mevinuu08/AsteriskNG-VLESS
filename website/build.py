"""Builds the website: python3 website/build.py <output folder>. Needs only Python."""
import json
import re
import shutil
import sys
from pathlib import Path

HERE = Path(__file__).parent
SITE = "https://mevinuu08.github.io/AsteriskNG-VLESS/"
REPO = "https://github.com/mevinuu08/AsteriskNG-VLESS"
# Language code: folder, name shown in the menu, font to load first, page about advanced use.
LANGUAGES = {
    "en": ("", "English", "onest.woff2", "advanced.md"),
    "zh-CN": ("zh/", "简体中文", "onest.woff2", "advanced_zh_CN.md"),
    "ru": ("ru/", "Русский", "onest.woff2", "advanced_ru.md"),
    "vi": ("vi/", "Tiếng Việt", "bevietnam-700.woff2", "advanced_vi.md"),
}


def build(output: Path) -> None:
    template = (HERE / "page.html").read_text(encoding="utf-8")
    texts = json.loads((HERE / "texts.json").read_text(encoding="utf-8"))
    logos = json.loads((HERE / "logos.json").read_text(encoding="utf-8"))
    if output.exists():
        sys.exit(f"{output} already exists")
    shutil.copytree(HERE / "assets", output / "assets")
    for name in ("style.css", "site.js"):
        shutil.copy(HERE / name, output / name)

    alternates = [f'<link rel="alternate" hreflang="{code}" href="{SITE}{folder}">' for code, (folder, *_) in LANGUAGES.items()]
    alternates.append(f'<link rel="alternate" hreflang="x-default" href="{SITE}">')
    for code, (folder, _, font, advanced) in LANGUAGES.items():
        root = "../" if folder else ""
        links = []
        for other, (other_folder, name, *_) in LANGUAGES.items():
            current = ' aria-current="page"' if other == code else ""
            links.append(f'<a href="{root + other_folder or "./"}" lang="{other}" hreflang="{other}"{current}>{name}</a>')
        text = dict(texts[code])
        questions = text.pop("questions")
        values = text | {f"logo_{name}": path for name, path in logos.items()} | {
            "lang": code, "path": folder, "root": root, "site": SITE, "repo": REPO, "font": font, "advanced": advanced,
            "dl": f"{REPO}/releases/latest/download/AsteriskNG-",
            "langs": "".join(links),
            "alternates": "\n".join(alternates),
            "faq": "".join(f"<details><summary>{q}</summary><p>{a}</p></details>" for q, a in questions),
        }
        # Texts may use {{repo}} themselves, so fill in twice.
        page = template
        for _ in range(2):
            page = re.sub(r"\{\{(\w+)\}\}", lambda m: values[m[1]], page)
        (output / folder).mkdir(parents=True, exist_ok=True)
        (output / folder / "index.html").write_text(page, encoding="utf-8")

    pages = "".join(f"  <url><loc>{SITE}{folder}</loc></url>\n" for folder, *_ in LANGUAGES.values())
    (output / "sitemap.xml").write_text(
        f'<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n{pages}</urlset>\n', encoding="utf-8")


if __name__ == "__main__":
    build(Path(sys.argv[1]))
