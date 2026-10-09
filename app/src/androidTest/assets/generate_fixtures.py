"""Original deterministic reader fixtures. Requires ReportLab, Pillow and bundled Poppler.

Run with --font pointing to FrankRuhlLibre[wght].ttf from Google Fonts (SIL OFL).
The font is embedded as a subset in the PDF; its license accompanies this fixture.
"""
from pathlib import Path
import argparse
import subprocess
import tempfile
import zipfile
from reportlab.pdfgen import canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont

parser = argparse.ArgumentParser()
parser.add_argument('--font', required=True)
parser.add_argument('--pdftoppm', required=True)
args = parser.parse_args()
out = Path(__file__).resolve().parent
pdfmetrics.registerFont(TTFont('FixtureHebrew', args.font))

def rtl_line(pdf, text, x, y, size=24):
    # Content stream emits logical Unicode order, glyph positions proceed right to left.
    text_object = pdf.beginText()
    text_object.setFont('FixtureHebrew', size)
    for char in text:
        advance = pdfmetrics.stringWidth(char, 'FixtureHebrew', size)
        x -= advance
        text_object.setTextOrigin(x, y)
        text_object.textOut(char)
    pdf.drawText(text_object)

pdf = canvas.Canvas(str(out / 'hebrew-text.pdf'), pagesize=(600, 800), invariant=1)
pdf.setTitle('Original Nina Hebrew text fixture')
pdf.setFont('Helvetica', 22)
pdf.drawString(50, 710, 'Nina 123 mixed English')
rtl_line(pdf, 'שלום עולם', 550, 640)
rtl_line(pdf, 'שָׁלוֹם מנוקד', 550, 570)
pdf.showPage()
pdf.setFont('Helvetica', 22)
pdf.drawString(50, 710, 'Second page 456')
rtl_line(pdf, 'עמוד שני שלום', 550, 640)
pdf.save()

# A blank cover must not make a text-bearing document appear image-only.
blank_cover = canvas.Canvas(str(out / 'hebrew-blank-cover.pdf'), pagesize=(600, 800), invariant=1)
blank_cover.setTitle('Original Nina blank-cover text fixture')
blank_cover.showPage()
rtl_line(blank_cover, 'עמוד שני שלום', 550, 640)
blank_cover.save()

with tempfile.TemporaryDirectory(prefix='nina-pdf-fixtures-') as tmp:
    image = Path(tmp) / 'scan'
    subprocess.run([args.pdftoppm, '-f', '1', '-singlefile', '-scale-to', '1000', '-png', str(out / 'hebrew-text.pdf'), str(image)], check=True)
    scan = canvas.Canvas(str(out / 'hebrew-scan.pdf'), pagesize=(600, 800), invariant=1)
    scan.setTitle('Original Nina image-only fixture')
    scan.drawImage(str(image) + '.png', 0, 0, width=600, height=800)
    scan.save()

(out / 'malformed.pdf').write_bytes(b'%PDF-1.7\n1 0 obj\n<</Type /Catalog>>\ntruncated')
chapter = '''<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="he" dir="rtl"><head><title>פרק ראשון</title></head><body><h1>נינה: ספר בדיקה</h1><p>שלום שָׁלוֹם עולם. Nina 123 mixed English</p>''' + ''.join(f'<p>פסקה {i}: קוראים בעברית ובאנגלית. Nina {i} test</p>' for i in range(80)) + '</body></html>'
with zipfile.ZipFile(out / 'hebrew.epub', 'w') as epub:
    epub.writestr('mimetype', 'application/epub+zip', compress_type=zipfile.ZIP_STORED)
    epub.writestr('META-INF/container.xml', '<?xml version="1.0"?><container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" version="1.0"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
    epub.writestr('OEBPS/content.opf', '<?xml version="1.0" encoding="UTF-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="book"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="book">urn:nina:test:hebrew</dc:identifier><dc:title>ספר בדיקה מקורי</dc:title><dc:language>he</dc:language><meta property="dcterms:modified">2026-10-08T00:00:00Z</meta></metadata><manifest><item id="chapter" href="chapter.xhtml" media-type="application/xhtml+xml"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/></manifest><spine page-progression-direction="rtl"><itemref idref="chapter"/></spine></package>')
    epub.writestr('OEBPS/chapter.xhtml', chapter)
    epub.writestr('OEBPS/nav.xhtml', '<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" dir="rtl"><head><title>תוכן עניינים</title></head><body><nav epub:type="toc"><ol><li><a href="chapter.xhtml">פרק ראשון</a></li></ol></nav></body></html>')
print('Generated hebrew-text.pdf, hebrew-blank-cover.pdf, hebrew-scan.pdf, malformed.pdf, hebrew.epub')
