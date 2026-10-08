package org.nina.core

import java.util.Base64

/** A self-contained document for the reading report. [body] and [scripts] are trusted generated markup. */
internal fun readingReportDocument(
    title: String,
    body: String,
    scripts: String,
    uiFont: ByteArray? = null,
    uiFontLicense: String? = null,
): String {
    val fontFace = uiFont?.let { bytes ->
        val encoded = Base64.getEncoder().encodeToString(bytes)
        """@font-face{font-family:"Report Heebo";src:url("data:font/ttf;base64,$encoded") format("truetype");font-style:normal;font-weight:100 900;font-display:swap}"""
    }.orEmpty()
    return """
<!doctype html>
<html lang="he" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; font-src data:; img-src 'none'; connect-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none'">
<meta name="color-scheme" content="light">
<title>${htmlEscape(title)}</title>
<style>
$fontFace
:root{
  color-scheme:light;
  --bg:#f4f6fa;
  --surface:#fff;
  --ink:#292d34;
  --muted:#626d7b;
  --accent:#315ca8;
  --accent-hover:#244b91;
  --accent-soft:#eaf0fa;
  --border:#dce3ec;
  --track:#e7ecf3;
  --shadow:0 8px 28px rgba(33,48,73,.055);
  --radius-sm:16px;
  --radius-md:24px;
  --radius-lg:32px;
  font-family:"Report Heebo",Heebo,Arial,sans-serif;
  font-synthesis:none;
}
*,*::before,*::after{box-sizing:border-box}
html{scroll-behavior:smooth}
body{margin:0;background:var(--bg);color:var(--ink);font-size:15px;line-height:1.55}
button{font:inherit}
button:focus-visible,summary:focus-visible,a:focus-visible{outline:3px solid var(--accent);outline-offset:3px}
.table-scroll:focus-visible,.period-panel:focus-visible{outline:3px solid var(--accent);outline-offset:3px}
.skip-link{position:absolute;z-index:10;inset-block-start:8px;inset-inline-start:8px;transform:translateY(-150%);padding:10px 16px;border-radius:var(--radius-sm);background:var(--surface);color:var(--accent);font-weight:700}
.skip-link:focus{transform:none}
.report-shell{width:min(100% - 48px,1360px);margin-inline:auto;padding-block:32px 72px}
.report-header{display:flex;align-items:flex-start;justify-content:space-between;gap:24px;margin-block-end:28px}
.header-copy{display:flex;align-items:center;gap:20px;min-width:0}
.brand-mark{display:grid;place-items:center;flex:none;inline-size:60px;block-size:60px;border-radius:20px;background:var(--accent);color:#fff;font-size:26px;font-weight:800;line-height:1;box-shadow:0 8px 18px rgba(49,92,168,.18)}
h1,h2,h3,p{margin-block-start:0}
h1{margin-block-end:8px;font-size:clamp(1.7rem,2.5vw,2.4rem);font-weight:800;line-height:1.25;letter-spacing:-.035em}
h2{font-size:1.2rem;line-height:1.35;letter-spacing:-.01em}
.report-meta{display:flex;flex-wrap:wrap;gap:4px 16px;color:var(--muted);font-size:.875rem}
.meta-item{display:inline-flex;align-items:baseline;gap:5px;min-width:0;overflow-wrap:anywhere}
.meta-item time,.meta-item bdi{unicode-bidi:isolate}
.report-actions{display:flex;align-items:center;justify-content:flex-end;gap:8px;flex:none}
.print-button{display:inline-flex;align-items:center;justify-content:center;gap:8px;min-block-size:44px;padding:9px 18px;border:1px solid var(--border);border-radius:var(--radius-sm);background:var(--surface);color:var(--accent);font-weight:700;cursor:pointer;transition:background-color .16s ease,border-color .16s ease}
.print-button:hover{background:var(--accent-soft);border-color:#b4c6e2}
.metrics{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));gap:16px;margin-block-end:24px}
.metric{display:flex;flex-direction:column;justify-content:space-between;min-width:0;min-height:150px;padding:24px;border:1px solid var(--border);border-radius:var(--radius-md);background:var(--surface);box-shadow:var(--shadow)}
.metric-primary{grid-column:span 2;background:var(--accent);border-color:var(--accent);color:#fff;box-shadow:0 10px 28px rgba(49,92,168,.16)}
.metric-value{display:block;min-width:0;overflow-wrap:anywhere;text-align:end;font-size:clamp(1.7rem,2.7vw,2.7rem);font-weight:800;line-height:1.1;letter-spacing:-.035em;font-variant-numeric:tabular-nums}
.metric-primary .metric-value{font-size:clamp(2.7rem,4.5vw,4.8rem)}
.metric-label{display:block;margin-block-start:20px;color:var(--muted);font-size:.9rem;font-weight:600;line-height:1.35}
.metric-primary .metric-label{color:#edf3ff}
.metric-unit{font-size:.42em;font-weight:600;letter-spacing:0}
.report-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));align-items:start;gap:20px}
.card{min-width:0;padding:26px;border:1px solid var(--border);border-radius:var(--radius-lg);background:var(--surface);box-shadow:var(--shadow)}
.period-card,.book-card{min-width:0}
.card-header{display:flex;align-items:flex-start;justify-content:space-between;flex-wrap:wrap;gap:12px;margin-block-end:20px}
.card-title{margin:0;font-size:1.25rem;font-weight:750;line-height:1.35}
.card-description{max-width:65ch;margin:6px 0 0;color:var(--muted);font-size:.875rem;line-height:1.55}
.segmented-control{display:flex;flex-wrap:wrap;align-items:center;gap:4px;max-width:100%;padding:4px;border:1px solid var(--border);border-radius:var(--radius-sm);background:#f2f5f9}
.period-tab{display:inline-flex;align-items:center;justify-content:center;min-block-size:44px;min-inline-size:54px;padding:8px 14px;border:0;border-radius:12px;background:transparent;color:var(--muted);font-weight:700;white-space:nowrap;cursor:pointer;transition:background-color .16s ease,color .16s ease,box-shadow .16s ease}
.period-tab:hover{color:var(--accent)}
.period-tab[aria-selected="true"]{background:var(--surface);color:var(--accent);box-shadow:0 1px 5px rgba(37,57,87,.12)}
[hidden]{display:none!important}
.chart{display:grid;gap:0;margin-block:8px 22px}
.chart-row{display:grid;grid-template-columns:minmax(0,10rem) minmax(2rem,1fr) 4.5rem;align-items:center;gap:12px;min-height:45px;padding-block:7px;border-block-end:1px solid #eef1f5}
.chart-row:last-child{border-block-end:0}
.chart-label{min-width:0;color:#414b57;font-size:.875rem;line-height:1.35;overflow-wrap:anywhere}
.chart-label bdi{display:block;white-space:normal;overflow-wrap:anywhere}
.bar-track{display:block;min-width:0;block-size:9px;border-radius:99px;background:var(--track);overflow:hidden}
.bar-track svg{display:block;inline-size:100%;block-size:100%;overflow:hidden}
.bar-track rect:first-child{fill:var(--track)}
.bar-track rect:last-child{fill:var(--accent)}
.chart-value{color:var(--ink);font-size:.825rem;font-weight:750;font-variant-numeric:tabular-nums;text-align:end;white-space:nowrap;direction:ltr;unicode-bidi:isolate}
.table-scroll{max-inline-size:100%;overflow-x:auto;overscroll-behavior-inline:contain;-webkit-overflow-scrolling:touch;border:1px solid var(--border);border-radius:var(--radius-sm)}
.data-table{width:100%;min-width:29rem;border-collapse:collapse;table-layout:auto;background:var(--surface);font-size:.875rem}
.session-card .data-table{min-width:47rem}
.data-table caption{text-align:start;padding:0;position:absolute;inline-size:1px;block-size:1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap}
.data-table th,.data-table td{padding:12px 14px;border-block-end:1px solid #e9edf2;text-align:start;vertical-align:middle}
.data-table thead th{background:#f6f8fb;color:#526071;font-size:.78rem;font-weight:750;white-space:nowrap}
.data-table tbody tr:last-child td{border-block-end:0}
.data-table tbody td:first-child{overflow-wrap:anywhere}
.data-table tbody tr:hover{background:#f9fbfe}
.data-table .numeric{direction:ltr;unicode-bidi:isolate;text-align:end;font-variant-numeric:tabular-nums;white-space:nowrap}
.date-cell{direction:ltr;unicode-bidi:isolate;white-space:nowrap;font-variant-numeric:tabular-nums}
.book-cell{min-width:10rem;max-width:22rem;overflow-wrap:anywhere;font-weight:600}
.device-badge{display:inline-flex;align-items:center;max-width:16rem;padding:4px 9px;border-radius:8px;background:#f0f3f7;color:#515e6c;font-size:.78rem;overflow-wrap:anywhere}
.grouping-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin-block-start:20px}
.grouping-card{min-width:0;border:1px solid var(--border);border-radius:var(--radius-md);background:var(--surface);box-shadow:var(--shadow);overflow:hidden}
.grouping-card summary{display:flex;align-items:center;justify-content:space-between;gap:12px;min-block-size:56px;padding:15px 20px;font-weight:750;cursor:pointer;list-style:none}
.grouping-card summary:focus-visible{outline-offset:-4px}
.grouping-card summary::-webkit-details-marker{display:none}
.grouping-card summary::after{content:"⌄";color:var(--accent);font-size:1.25rem;line-height:1;transition:transform .16s ease}
.grouping-card[open] summary::after{transform:rotate(180deg)}
.grouping-card .table-scroll{margin:0 16px 16px}
.session-card{margin-block-start:20px}
.footnote{margin:20px 2px 0;color:var(--muted);font-size:.825rem;line-height:1.6}
.empty-state{display:grid;align-content:center;justify-items:center;min-height:130px;padding:24px;border:1px dashed #cbd7e8;border-radius:var(--radius-sm);background:#f8fafd;color:var(--muted);text-align:center;line-height:1.5}
.empty-state p:last-child{margin-block-end:0}
.sr-only{position:absolute!important;inline-size:1px!important;block-size:1px!important;padding:0!important;margin:-1px!important;overflow:hidden!important;clip:rect(0,0,0,0)!important;white-space:nowrap!important;border:0!important}
@media(max-width:1100px){
  .report-grid{grid-template-columns:1fr}
  .metrics{grid-template-columns:repeat(4,minmax(0,1fr))}
  .metric-primary{grid-column:span 2}
  .chart-row{grid-template-columns:minmax(0,12rem) minmax(2rem,1fr) 4.5rem}
}
@media(max-width:700px){
  .report-shell{width:min(100% - 32px,640px);padding-block:24px 48px}
  .report-header{flex-wrap:wrap;gap:16px}
  .header-copy{gap:14px}
  .brand-mark{inline-size:52px;block-size:52px;border-radius:16px;font-size:23px}
  .report-actions{width:100%;justify-content:flex-start}
  .metrics{grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
  .metric{min-height:128px;padding:18px;border-radius:var(--radius-sm)}
  .metric-primary{grid-column:span 2;min-height:156px}
  .metric-label{margin-block-start:16px}
  .card{padding:20px;border-radius:var(--radius-md)}
  .grouping-grid{grid-template-columns:1fr;gap:12px}
  .chart-row{grid-template-columns:minmax(0,6.5rem) minmax(2rem,1fr) 3.8rem;gap:8px}
  .chart-value,.chart-label{font-size:.8rem}
}
@media screen and (min-width:701px) and (max-width:1100px){
  .metrics>.metric:not(.metric-primary):nth-last-child(-n+2){grid-column:span 2}
}
@media(max-width:390px){
  .report-shell{width:calc(100% - 24px)}
  .card{padding:16px}
  .metric{padding:16px}
  .segmented-control{width:100%;justify-content:space-between}
  .period-tab{min-inline-size:0;flex:1;padding-inline:8px}
}
@media(prefers-reduced-motion:reduce){
  html{scroll-behavior:auto}
  .print-button,.period-tab,.grouping-card summary::after{transition:none}
}
@page{margin:14mm}
@media print{
  :root{--bg:#fff;--surface:#fff;--shadow:none}
  body{background:#fff;color:#111;font-size:10pt;-webkit-print-color-adjust:exact;print-color-adjust:exact}
  .report-shell{width:100%;max-width:none;padding:0;margin:0}
  .skip-link,.report-actions,.segmented-control,.print-button{display:none!important}
  .report-header{margin-block-end:16px}
  .brand-mark{box-shadow:none}
  .metrics{grid-template-columns:repeat(6,minmax(0,1fr));gap:8px;margin-block-end:14px}
  .metric{min-height:96px;padding:12px;border-radius:12px;box-shadow:none;break-inside:avoid}
  .metric-primary{grid-column:span 2;min-height:96px}
  .metric-value{font-size:18pt}
  .metric-primary .metric-value{font-size:28pt}
  .metric-label{margin-block-start:8px}
  .report-grid,.grouping-grid{display:block}
  .card,.grouping-card{margin-block:0 12px;padding:16px;border-radius:16px;box-shadow:none;break-inside:avoid}
  .grouping-card{padding:0}
  .grouping-card summary{padding:10px 14px}
  .grouping-card summary::after{display:none}
  .grouping-card:not([open]) > :not(summary){display:block!important}
  .grouping-card::details-content{display:block!important;content-visibility:visible!important}
  .period-panel[hidden]{display:block!important}
  .chart-row{min-height:29px;padding-block:3px;break-inside:avoid}
  .table-scroll{overflow:visible;border:0}
  .data-table,.session-card .data-table{min-width:0;font-size:8pt}
  .data-table th,.data-table td{padding:5px 7px}
  .footnote{margin-block-start:10px}
}
</style>
</head>
<body>
<a class="skip-link" href="#report-main">לתוכן הדוח</a>
<main id="report-main" class="report-shell">$body</main>
${uiFontLicense?.let { "<template id=\"report-font-license\"><pre>${htmlEscape(it)}</pre></template>" }.orEmpty()}
$scripts
<script>
(() => {
  let closedGroups = [];
  window.addEventListener('beforeprint', () => {
    closedGroups = Array.from(document.querySelectorAll('.grouping-card:not([open])'));
    closedGroups.forEach(group => { group.open = true; });
  });
  window.addEventListener('afterprint', () => {
    closedGroups.forEach(group => { group.open = false; });
    closedGroups = [];
  });
})();
</script>
</body>
</html>
""".trimIndent()
}
