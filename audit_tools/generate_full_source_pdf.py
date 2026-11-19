#!/usr/bin/env python3
"""Produce a byte-verified source-code PDF, source ZIP, and Git-history bundle.

Reads the pinned Git commit using Git plumbing. Never regenerates or edits application
sources. The ZIP and embedded PDF attachment preserve original bytes (including whitespace).
"""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile
from collections import Counter
from datetime import datetime, timezone

from reportlab.lib.pagesizes import landscape, A4
from reportlab.pdfgen import canvas
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from pypdf import PdfReader, PdfWriter

TARGET = os.environ.get("IGNACIO_SOURCE_SHA", "cdf3b97559285024e789a5b5ad54bf7d6590b402")
SOURCE_REF = "clean-v2/searx-partial-source-integration-v711-20261119"
LABEL = "IGNACIO_v7.1.1_20261119"
OUTPUT = Path("exports")
OUTPUT.mkdir(parents=True, exist_ok=True)

def git(*args: str) -> bytes:
    return subprocess.check_output(["git", *args], stderr=subprocess.PIPE)

def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()

def git_blob_id(data: bytes) -> str:
    return hashlib.sha1(b"blob " + str(len(data)).encode("ascii") + b"\0" + data).hexdigest()

def source_lines(data: bytes) -> list[bytes]:
    if not data:
        return []
    pieces = data.split(b"\n")
    if data.endswith(b"\n"):
        pieces.pop()
    return pieces

def collect() -> tuple[list[dict], list[dict]]:
    entries: list[dict] = []
    records = git("ls-tree", "-rz", "--full-tree", TARGET).split(b"\0")
    for item in records:
        if not item:
            continue
        head, raw_path = item.split(b"\t", 1)
        mode, typ, blob_sha = head.decode("ascii").split(" ")
        if typ != "blob":
            raise RuntimeError(f"Unexpected non-blob Git leaf: {raw_path!r}")
        path = raw_path.decode("utf-8")
        data = git("cat-file", "blob", blob_sha)
        if git_blob_id(data) != blob_sha:
            raise RuntimeError(f"Git blob integrity failed: {path}")
        rows = source_lines(data)
        bad_utf8 = False
        try:
            data.decode("utf-8")
        except UnicodeDecodeError:
            bad_utf8 = True
        trailing = [i for i, raw in enumerate(rows, 1)
                    if raw.rstrip(b"\r").endswith((b" ", b"\t"))]
        tabs = [i for i, raw in enumerate(rows, 1) if b"\t" in raw]
        crlf = data.count(b"\r\n")
        entry = {
            "path": path, "mode": mode, "git_blob_sha1": blob_sha,
            "sha256": sha256(data), "size_bytes": len(data),
            "line_count": len(rows), "trailing_whitespace_lines": trailing,
            "tab_lines": tabs, "crlf_count": crlf,
            "ends_with_newline": data.endswith(b"\n"),
            "utf8_decodable": not bad_utf8,
            "_data": data,
        }
        entries.append(entry)
    entries.sort(key=lambda e: e["path"])
    commit_raw = git("show", "-s", "--format=%H%n%cI%n%s", TARGET).decode("utf-8").splitlines()
    history_raw = git("log", "--reverse", "--format=%H%x09%cI%x09%s", TARGET).decode("utf-8", errors="replace")
    history = []
    for ln in history_raw.splitlines():
        parts = ln.split("\t", 2)
        if len(parts) == 3:
            history.append({"commit": parts[0], "committer_date": parts[1], "subject": parts[2]})
    meta = [{
        "repository": "zalfaoac-alt/Ecangi-ai-agent",
        "source_ref": SOURCE_REF,
        "source_commit": TARGET,
        "commit_timestamp": commit_raw[1] if len(commit_raw) > 1 else "unknown",
        "commit_subject": commit_raw[2] if len(commit_raw) > 2 else "",
        "file_count": len(entries),
        "total_source_bytes": sum(e["size_bytes"] for e in entries),
        "history_commit_count": len(history),
        "generated_utc": datetime.now(timezone.utc).isoformat()
    }]
    return entries, [meta[0], history]

def prepare_zip(entries: list[dict], metadata: dict, history: list[dict]) -> tuple[Path, dict]:
    archive = OUTPUT / f"{LABEL}_EXACT_SOURCE.zip"
    manifest = {
        "source_metadata": metadata,
        "files": [{k: v for k, v in e.items() if k != "_data"} for e in entries],
        "commit_history": history
    }
    manifest_json = json.dumps(manifest, ensure_ascii=False, indent=2).encode("utf-8") + b"\n"
    (OUTPUT / f"{LABEL}_MANIFEST.json").write_bytes(manifest_json)
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED,
                         compresslevel=9, allowZip64=True) as zf:
        for e in entries:
            zi = zipfile.ZipInfo(e["path"], date_time=(2026, 11, 19, 0, 0, 0))
            zi.external_attr = ((0o100755 if e["mode"] == "100755" else 0o100644) << 16)
            zi.compress_type = zipfile.ZIP_DEFLATED
            zf.writestr(zi, e["_data"])
        zf.writestr("AUDIT_MANIFEST.json", manifest_json)
    with zipfile.ZipFile(archive, "r") as zf:
        for e in entries:
            data = zf.read(e["path"])
            if len(data) != e["size_bytes"] or sha256(data) != e["sha256"]:
                raise RuntimeError(f"ZIP verification failed for {e['path']}")
    metadata["exact_source_zip_sha256"] = sha256(archive.read_bytes())
    return archive, manifest

FONT = "Courier"
for candidate in (
    "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf",
    "/usr/share/fonts/truetype/liberation2/LiberationMono-Regular.ttf",
):
    if Path(candidate).exists():
        pdfmetrics.registerFont(TTFont("SourceMono", candidate))
        FONT = "SourceMono"
        break

class SourcePdf:
    def __init__(self, path: Path, metadata: dict):
        self.width, self.height = landscape(A4)
        self.c = canvas.Canvas(str(path), pagesize=(self.width, self.height), pageCompression=1)
        self.c.setTitle("IGNACIO AI agent v7.1.1 - Complete Git source audit")
        self.c.setAuthor("Git-source automated audit exporter")
        self.c.setSubject(f"Original-source snapshot {TARGET}; byte-identical ZIP attached separately")
        self.metadata = metadata
        self.page = 0
        self.section = ""
        self.y = 0
        self.lmargin = 33
        self.rmargin = 30
        self.top = 51
        self.bottom = 37
        self.line_height = 9.0
        self.font_size = 6.8
        self.number_width = 42
        self.code_font_size = 6.45
        self.code_char_width = pdfmetrics.stringWidth("M", FONT, self.code_font_size)
        self.columns = max(50, int((self.width-self.lmargin-self.rmargin-self.number_width)/self.code_char_width))
    def new_page(self, section: str):
        if self.page:
            self.c.showPage()
        self.page += 1
        self.section = section
        self.y = self.height - self.top
        self.c.setFillColorRGB(.17,.22,.32)
        self.c.rect(0, self.height-35, self.width, 35, fill=1, stroke=0)
        self.c.setFont(FONT, 8)
        self.c.setFillColorRGB(1,1,1)
        top = f"IGNACIO AI AGENT | SOURCE CODE AUDIT | {TARGET[:12]}"
        self.c.drawString(self.lmargin, self.height-22, top)
        self.c.setFont(FONT, 7)
        self.c.setFillColorRGB(.34,.35,.39)
        self.c.drawString(self.lmargin, 20, f"Git commit: {TARGET} | Page {self.page}")
        short = section if len(section) < 83 else "..." + section[-80:]
        self.c.drawRightString(self.width-self.rmargin, 20, short)
    def ensure(self, n: float=1):
        if self.page == 0 or self.y - n*self.line_height < self.bottom:
            self.new_page(self.section or "Cover")
    def put(self, text: str="", size: float|None=None, extra_gap: float=0, color=None):
        size = size or self.font_size
        self.ensure()
        self.c.setFont(FONT, size)
        self.c.setFillColorRGB(*(color or (.13,.15,.20)))
        # Clip long presentation-only metadata at the margin; exact data lives in the manifest.
        max_w = self.width-self.lmargin-self.rmargin
        while pdfmetrics.stringWidth(text, FONT, size) > max_w and len(text)>5:
            text=text[:-4]+"..."
        self.c.drawString(self.lmargin, self.y, text)
        self.y -= self.line_height + extra_gap
    def heading(self, text: str):
        self.ensure(3)
        self.put(text, size=10, extra_gap=4, color=(.12,.28,.49))
    def code_line(self, line_no: int, raw: bytes, has_lf: bool=True):
        text = raw.decode("utf-8", "backslashreplace")
        if text.endswith("\r"):
            text = text[:-1]
        has_tab = "\t" in text
        trailing = len(text.rstrip(" \t")) != len(text)
        # In the visual representation, tabs are expanded and trailing spaces are marked.
        # A byte-exact version of this line is present in the attached source ZIP.
        display = text.expandtabs(4)
        if trailing:
            stripped_len = len(display.rstrip(" "))
            display = display[:stripped_len] + ("\u00b7" * (len(display)-stripped_len))
        display = "".join(ch if (ch >= " " or ch == "\t") else f"\\x{ord(ch):02x}" for ch in display)
        chunks = [display[i:i+self.columns] for i in range(0,len(display),self.columns)] or [""]
        for part_index, chunk in enumerate(chunks):
            self.ensure()
            tag = f"{line_no:>5}{'T' if has_tab else ' '}{'W' if trailing else ' '}|" if part_index == 0 else "      > |"
            self.c.setFont(FONT, 6.2)
            self.c.setFillColorRGB(.40,.43,.49)
            self.c.drawString(self.lmargin, self.y, tag)
            self.c.setFont(FONT, self.code_font_size)
            self.c.setFillColorRGB(.07,.09,.13)
            self.c.drawString(self.lmargin+self.number_width,self.y,chunk)
            self.y -= 8.4
    def finish(self) -> int:
        self.c.save()
        return self.page

def build_pdf(entries: list[dict], metadata: dict, history: list[dict], zip_path: Path) -> Path:
    before = OUTPUT / f".{LABEL}_unattached.pdf"
    final = OUTPUT / f"{LABEL}_FULL_SOURCE.pdf"
    doc=SourcePdf(before, metadata)
    doc.new_page("Introduction")
    doc.heading("IGNACIO AI AGENT - FULL SOURCE CODE AUDIT")
    doc.put("Source: https://github.com/zalfaoac-alt/Ecangi-ai-agent")
    doc.put("Source branch: " + SOURCE_REF)
    doc.put("Pinned source Git commit: " + TARGET)
    doc.put("Commit date: "+metadata["commit_timestamp"])
    doc.put("Application version in selected source: 7.1.1")
    doc.put("Files in the verified Git tree: " + str(metadata["file_count"]))
    doc.put("Source bytes, excluding Git metadata: " + str(metadata["total_source_bytes"]))
    doc.put("Git ancestry commits listed in appendix: " + str(metadata["history_commit_count"]))
    doc.put("SHA-256 of exact source ZIP: " + metadata["exact_source_zip_sha256"], size=6.4)
    doc.put("")
    doc.heading("What is included")
    for ln in [
        "1) A complete alphabetical file index, with SHA-256 / Git blob SHA-1 for each file.",
        "2) Each of the original tracked files, line by line, without omission.",
        "3) All application Kotlin, Java/XML resources, Gradle/build, tests and documentation.",
        "4) Chronological commit ancestry of the pinned source commit.",
        "5) An embedded exact-byte ZIP source archive accessible via capable PDF readers.",
        "6) A separate ZIP archive and full Git-history bundle alongside this PDF.",
        "",
        "Important fidelity notes:",
        " - The exact original bytes are in the attached ZIP. The PDF is a visual reading copy.",
        " - Source line numbers are in the left margin and are NOT part of the source file.",
        " - T = a line with at least one TAB; W = trailing space/tab, displayed with middle dots.",
        " - Long code lines are VISUALLY wrapped, with continuation marker in the margin.",
        " - CRLF, tabs, trailing whitespace and EOF newline are recorded in the JSON manifest.",
        " - This report is a source snapshot, not a proof of CI/build or device runtime fitness.",
        " - Git commit history is listed; historical revisions are preserved in the Git bundle.",
        " - This source can contain sensitive implementation details: share only with trusted auditors.",
    ]: doc.put(ln, size=7.0)
    doc.new_page("File index")
    doc.heading("COMPLETE FILE INDEX")
    for i,e in enumerate(entries,1):
        doc.put(f"{i:03d} | {e['size_bytes']:>7} bytes | {e['line_count']:>5} lines | {e['path']}",size=6.6)
    doc.new_page("File checksums")
    doc.heading("ALL FILE SHA-256 DIGESTS (FULL LENGTH)")
    for i,e in enumerate(entries,1):
        doc.ensure(3)
        doc.put(f"{i:03d} {e['path']}",size=6.5)
        doc.put(" SHA256 "+e["sha256"],size=6.2)
        doc.put(" GitSHA "+e["git_blob_sha1"]+"  mode="+e["mode"],size=6.2)
    for i,e in enumerate(entries,1):
        path=e["path"]
        doc.new_page(path)
        doc.c.bookmarkPage(f"file_{i}")
        doc.c.addOutlineEntry(f"{i:03d}: {path}",f"file_{i}",level=0,closed=True)
        doc.heading(f"FILE {i}/{len(entries)} : {path}")
        doc.put(f"Bytes={e['size_bytes']}  Lines={e['line_count']}  UTF8={e['utf8_decodable']}  CRLF={e['crlf_count']}  EOF_LF={e['ends_with_newline']}",size=6.5)
        doc.put(f"SHA256={e['sha256']}",size=6.5)
        doc.put(f"GIT-BLOB={e['git_blob_sha1']}",size=6.5,extra_gap=4)
        if e["utf8_decodable"]:
            for n,row in enumerate(source_lines(e["_data"]),1):
                doc.code_line(n,row)
        else:
            doc.put("NON-UTF8 FILE: complete hexadecimal dump follows; the ZIP preserves exact bytes.")
            for offset in range(0,len(e["_data"]),16):
                part=e["_data"][offset:offset+16]
                doc.code_line(offset//16+1,(f"{offset:08x}  "+part.hex(" ")).encode("ascii"))
    doc.new_page("Source whitespace audit")
    doc.heading("SPECIAL WHITESPACE INDEX")
    doc.put("All spaces remain intact inside the ZIP. The lists below identify tabs and trailing whitespace.")
    for e in entries:
        if not e["tab_lines"] and not e["trailing_whitespace_lines"] and not e["crlf_count"]:
            continue
        doc.ensure(3)
        doc.put(e["path"],size=6.5)
        doc.put(" TABS: "+",".join(map(str,e["tab_lines"]))[:180],size=6.2)
        doc.put(" TRAILING: "+",".join(map(str,e["trailing_whitespace_lines"]))[:180] + f" | CRLF={e['crlf_count']}",size=6.2)
    doc.new_page("Historical commit chronology")
    doc.heading("HISTORICAL GIT COMMIT ANCESTRY - OLDEST TO NEWEST")
    doc.put("Commit ancestry is not all historic file contents. Full refs are in the separate .bundle.")
    for i,h in enumerate(history,1):
        doc.ensure(2)
        doc.put(f"{i:04d}  {h['committer_date']}  {h['commit']}",size=6.3)
        subject=h["subject"]
        for start in range(0,len(subject),140):
            doc.put("    "+subject[start:start+140],size=6.2)
    pages=doc.finish()
    writer=PdfWriter()
    writer.append(str(before), import_outline=True)
    writer.add_attachment(filename=zip_path.name, data=zip_path.read_bytes())
    writer.add_metadata({"/Title":"IGNACIO AI Agent v7.1.1 Full Source Code",
                         "/Subject": f"Verified Git snapshot {TARGET}; full ZIP embedded",
                         "/Author":"Automated source snapshot exporter"})
    with final.open("wb") as f:
        writer.write(f)
    before.unlink(missing_ok=True)
    reader=PdfReader(str(final))
    if len(reader.pages)!=pages:
        raise RuntimeError(f"PDF pages verification failed {len(reader.pages)} != {pages}")
    if "/Names" not in reader.trailer["/Root"]:
        raise RuntimeError("PDF attachment catalog missing")
    print(f"PDF verification: {len(reader.pages)} pages, embedded ZIP attached",flush=True)
    return final

def main():
    entries, (meta,history)=collect()
    expected_count=303
    expected_bytes=1070418
    if len(entries)!=expected_count or sum(e["size_bytes"] for e in entries)!=expected_bytes:
        raise RuntimeError(f"Unexpected pinned source tree: {len(entries)} files / "
                           f"{sum(e['size_bytes'] for e in entries)} bytes")
    archive,manifest=prepare_zip(entries,meta,history)
    pdf=build_pdf(entries,meta,history,archive)
    bundle=OUTPUT/f"{LABEL}_FULL_GIT_HISTORY.bundle"
    git("bundle","create",str(bundle),"--all")
    git("bundle","verify",str(bundle))
    outfiles=[pdf,archive,bundle,OUTPUT/f"{LABEL}_MANIFEST.json"]
    sums="\n".join(f"{sha256(p.read_bytes())}  {p.name}" for p in outfiles)+"\n"
    (OUTPUT/f"{LABEL}_SHA256SUMS.txt").write_text(sums,encoding="utf-8")
    print("VERIFIED:",json.dumps({
        "source_sha":TARGET,
        "file_count":len(entries),
        "source_bytes":sum(e["size_bytes"] for e in entries),
        "history_commits":len(history),
        "pdf_bytes":pdf.stat().st_size,
        "zip_bytes":archive.stat().st_size,
        "files":[str(x) for x in outfiles],
    }),flush=True)

if __name__=="__main__":
    main()
