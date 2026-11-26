"""Chạy từ thư mục backend. Cần Python 3.9+, Maven hoặc Gradle."""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from datetime import datetime
from urllib.parse import urlsplit
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parent
os.chdir(ROOT)
DOCS = ROOT / "docs"
ENV = os.environ.copy()
CONFIG = ROOT / "tests" / "local" / "th5.json"
TEST_CLASSES = ("Th5ValidationTest", "Th5ApiTest")


def configure():
    if CONFIG.exists():
        ENV.update(json.loads(CONFIG.read_text(encoding="utf-8-sig")))
    url = ENV.get("TH5_DB_URL", "")
    user = ENV.get("TH5_DB_USER", "")
    if not (url.startswith("jdbc:postgresql://") and urlsplit(url[5:]).hostname
            and user and ENV.get("TH5_DB_PASSWORD")):
        raise ValueError("Điền kết nối PostgreSQL dành cho test vào tests/local/th5.json.")
    ENV.update(SPRING_DATASOURCE_URL=url, SPRING_DATASOURCE_USERNAME=user,
               SPRING_DATASOURCE_PASSWORD=ENV["TH5_DB_PASSWORD"],
               SPRING_JPA_HIBERNATE_DDL_AUTO="none", SPRING_SQL_INIT_MODE="never",
               SPRING_FLYWAY_ENABLED="false", SPRING_LIQUIBASE_ENABLED="false",
               SPRING_JPA_SHOW_SQL="false", SERVER_PORT="18081")


def build_command():
    windows = os.name == "nt"
    if Path("pom.xml").is_file():
        wrapper = Path("mvnw.cmd" if windows else "mvnw")
        mode, system = "maven", "mvn"
    elif any(Path(f).exists() for f in ["build.gradle", "build.gradle.kts"]):
        wrapper = Path("gradlew.bat" if windows else "gradlew")
        mode, system = "gradle", "gradle"
    else:
        raise ValueError("Thiếu pom.xml hoặc build.gradle(.kts). Chép bộ bài vào gốc backend đầy đủ.")
    if wrapper.is_file():
        cmd = [str(wrapper.resolve())] if windows else ["sh", str(wrapper)]
    else:
        binary = shutil.which(system)
        if not binary:
            raise ValueError("Cần cài " + system + " hoặc khôi phục wrapper của dự án.")
        cmd = [binary]
    return mode, cmd


def install_java():
    dest = Path("src/test/java/com/nhom6/motofix/th5")
    dest.mkdir(parents=True, exist_ok=True)
    for name, folder in zip(TEST_CLASSES, ("unit", "integration")):
        src = Path("tests") / folder / (name + ".java")
        target = dest / src.name
        if target.exists() and target.read_bytes() != src.read_bytes():
            raise ValueError(f"{target} đã được chỉnh riêng. Đồng bộ với {src} rồi chạy lại.")
        if not target.exists():
            shutil.copyfile(src, target)


def redact(line):
    for key in ("TH5_DB_PASSWORD", "TH5_PASSWORD", "TH5_DB_URL", "TH5_DB_USER"):
        if ENV.get(key):
            line = line.replace(ENV[key], "[ẩn]")
    return re.sub(r'eyJ[\w-]+\.[\w-]+\.[\w-]+', '[JWT]', line)


def run(cmd, lines):
    process = subprocess.Popen(cmd, env=ENV, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                               text=True, encoding="utf-8", errors="replace")
    for line in process.stdout:
        line = redact(line.rstrip())
        print(line, flush=True)
        lines.append(line)
    return process.wait()


def suite():
    lines = ["MotoFix TH5 | " + datetime.now().astimezone().isoformat(timespec="seconds")]
    results = {}
    failed = False
    for stage in ("UI unit", "JUnit", "E2E"):
        lines.append("\n--- " + stage + " ---")
        try:
            if stage == "UI unit":
                code = run(["node", "--test", "--test-reporter=tap", "tests/unit/ui-v6.test.cjs"], lines)
                if any(re.search(r"\b(?:ok|not ok) 1 - TC-09", s) for s in lines):
                    results[9] = ("Pass" if code == 0 else "Fail", "Xem TAP TC-09")
            elif stage == "JUnit":
                mode, cmd = build_command()
                configure()
                install_java()
                if mode == "maven":
                    reports = Path("target/surefire-reports")
                    args = ["-Dtest=" + ",".join(TEST_CLASSES), "test"]
                else:
                    reports = Path("build/test-results/test")
                    args = ["test", "--rerun-tasks"]
                    for name in TEST_CLASSES:
                        args.extend(["--tests", "*." + name])
                # Old XML must never be mistaken for a fresh result.
                paths = [reports / ("TEST-com.nhom6.motofix.th5." + n + ".xml") for n in TEST_CLASSES]
                for path in paths:
                    if path.exists():
                        path.unlink()
                code = run(cmd + args, lines)
                for path in paths:
                    if not path.exists():
                        continue
                    for tc in ET.parse(path).iter("testcase"):
                        match = re.match(r"tc(\d+)_", tc.get("name", ""))
                        if match and tc.find("skipped") is None:
                            bad = tc.find("failure") is not None or tc.find("error") is not None
                            results[int(match[1])] = ("Fail" if bad else "Pass", tc.get("name").split("(")[0])
            else:
                configure()
                code = run([sys.executable, "tests/e2e/login.py"], lines)
                results[15] = ("Fail" if code else "Pass", "Xem log Chromium TC-15")
            failed |= code != 0
        except (OSError, ValueError, KeyError) as exc:
            message = redact(str(exc))
            print(message)
            lines.append("BLOCKED | " + message)
            failed = True
    table = DOCS / "TEST_CASES.md"
    rows = table.read_text(encoding="utf-8").splitlines()
    for i, row in enumerate(rows):
        match = re.match(r"\| TC-(\d+) ", row)
        if match:
            n = int(match[1])
            status, actual = results.get(n, ("—", "Chưa có kết quả"))
            rows[i] = row.rsplit("|", 3)[0] + f"| {actual} | {status} |"
    table.write_text("\n".join(rows) + "\n", encoding="utf-8")
    lines += ["", f"Đã có kết quả {len(results)}/16 ca.",
              *[f"TC-{n:02d} {v[0]} | {v[1]}" for n, v in sorted(results.items())]]
    (DOCS / "test-results.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
    return int(failed or len(results) != 16)


if __name__ == "__main__":
    if "--serve" in sys.argv:
        configure()
        mode, cmd = build_command()
        sys.exit(subprocess.call(cmd + (["spring-boot:run"] if mode == "maven" else ["bootRun"]), env=ENV))
    sys.exit(suite())
