#!/usr/bin/env python3
"""Build docs/project-report.html from docs/project-report.md.

The report uses a fixed cover, a generated contents page, and Inline CSS so the
HTML is self-contained. Requires the Python ``markdown`` package.

Print the PDF with a headless Chromium browser, for example:

    msedge --headless=new --disable-gpu --no-pdf-header-footer \
        --print-to-pdf=docs/project-report.pdf docs/project-report.html
"""

from __future__ import annotations

import re
from pathlib import Path

import markdown

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "docs" / "project-report.md"
TARGET = ROOT / "docs" / "project-report.html"

CSS = """
:root { color-scheme: light; }
* { box-sizing: border-box; }
body {
  margin: 0;
  font-family: "Segoe UI", -apple-system, BlinkMacSystemFont, Roboto, Arial, sans-serif;
  font-size: 10.5pt;
  line-height: 1.48;
  color: #1d2733;
}
.cover {
  min-height: 240mm;
  display: flex;
  flex-direction: column;
  justify-content: center;
  page-break-after: always;
}
.cover h1 {
  font-size: 34pt;
  line-height: 1.1;
  margin: 0 0 10mm 0;
  color: #0b3a5b;
  letter-spacing: -0.5pt;
}
.cover p { font-size: 12pt; color: #34495e; margin: 0 0 4mm 0; max-width: 150mm; }
.cover p:last-child { font-size: 10pt; color: #6b7a88; margin-top: 8mm; }
.cover::after {
  content: "";
  display: block;
  width: 48mm;
  height: 2.5mm;
  background: #0b6e99;
  margin-top: 12mm;
}
.toc {
  page-break-after: always;
  font-size: 10pt;
}
.toc h2 { font-size: 20pt; margin: 0 0 6mm 0; color: #0b3a5b; }
.toc ul { list-style: none; padding-left: 0; margin: 0; }
.toc ul ul { padding-left: 6mm; }
.toc li { margin: 1.6mm 0; }
.toc a { color: #1d2733; text-decoration: none; }
.toc > ul > li > a { font-weight: 600; }
h2 {
  font-size: 19pt;
  color: #0b3a5b;
  margin: 8mm 0 4mm 0;
  padding-bottom: 2mm;
  border-bottom: 0.6pt solid #c9d6df;
  break-after: avoid;
}
h3 { font-size: 13.5pt; color: #0b5d82; margin: 7mm 0 2.5mm 0; break-after: avoid; }
h4 { font-size: 11.5pt; color: #1d2733; margin: 5mm 0 2mm 0; break-after: avoid; }
p { margin: 0 0 3mm 0; }
ul, ol { margin: 0 0 3mm 0; padding-left: 6mm; }
li { margin: 1.2mm 0; }
strong { color: #102a3c; }
a { color: #0b5d82; text-decoration: none; }
hr { border: none; border-top: 0.6pt solid #d7e0e7; margin: 6mm 0; }
blockquote {
  margin: 4mm 0;
  padding: 3mm 4mm;
  border-left: 3pt solid #0b6e99;
  background: #f3f8fb;
  color: #34495e;
}
code {
  font-family: "Cascadia Mono", Consolas, "Courier New", monospace;
  font-size: 8.6pt;
  background: #f2f5f7;
  border: 0.5pt solid #dde5ea;
  border-radius: 2pt;
  padding: 0.4mm 1.2mm;
}
pre {
  background: #f5f8fa;
  border: 0.5pt solid #dde5ea;
  border-radius: 3pt;
  padding: 3mm 4mm;
  overflow: hidden;
  break-inside: avoid;
}
pre code { background: transparent; border: none; padding: 0; font-size: 8.4pt; line-height: 1.35; }
table {
  width: 100%;
  border-collapse: collapse;
  margin: 3mm 0 5mm 0;
  font-size: 9pt;
  break-inside: auto;
}
thead { display: table-header-group; }
th, td { border: 0.5pt solid #c9d6df; padding: 1.7mm 2.2mm; vertical-align: top; text-align: left; }
th { background: #eaf2f7; color: #0b3a5b; font-weight: 600; }
tr { break-inside: avoid; }
"""


def inline(text: str) -> str:
    """Render one Markdown line without the surrounding paragraph."""
    rendered = markdown.markdown(text)
    if rendered.startswith("<p>") and rendered.endswith("</p>"):
        return rendered[3:-4]
    return rendered


def main() -> None:
    lines = SOURCE.read_text(encoding="utf-8").splitlines()
    title = lines[0].lstrip("#").strip()
    subtitle = inline(lines[2].strip())
    status = inline(lines[4].strip())
    body_markdown = "\n".join(lines[7:])

    md = markdown.Markdown(extensions=["tables", "fenced_code", "sane_lists", "toc"])
    body = md.convert(body_markdown)
    headings = re.findall(r'<h2 id="([^"]+)">(.*?)</h2>', body)
    toc = "\n".join(
        f'<li><a href="#{anchor}">{label}</a></li>' for anchor, label in headings
    )

    html = f"""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>{title}</title>
<style>{CSS}</style>
</head>
<body>
<section class="cover"><h1>{title}</h1>
<p>{subtitle}</p>
<p>{status}</p></section>
<section class="toc"><h2>Contents</h2><div class="toc">
<ul>
{toc}
</ul>
</div>
</section>
<main>{body}</main>
</body>
</html>
"""
    TARGET.write_text(html, encoding="utf-8", newline="\n")
    print(f"wrote {TARGET.relative_to(ROOT)} ({len(html):,} bytes, {len(headings)} top-level sections)")


if __name__ == "__main__":
    main()
