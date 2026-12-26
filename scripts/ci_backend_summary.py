"""Render counts only. Test output and JVM properties stay out of the job summary."""

from pathlib import Path
from xml.etree import ElementTree as ET


def test_counts(target):
    reports = list(target.glob("surefire-reports/TEST-*.xml"))
    if not reports:
        return ["—"] * 4
    totals = dict.fromkeys(("tests", "failures", "errors", "skipped"), 0)
    for report in reports:
        suite = ET.parse(report).getroot()
        for field in totals:
            totals[field] += int(suite.attrib[field])
    return list(totals.values())


def spotbugs_counts(target):
    report = target / "spotbugsXml.xml"
    if not report.is_file():
        return ["—", "—"]
    bugs = ET.parse(report).getroot()
    return [len(bugs.findall(f"BugInstance[@priority='{p}']")) for p in (1, 2)]


def read_counts(reader, target, width):
    try:
        return reader(target)
    except (OSError, ET.ParseError, KeyError, ValueError, LookupError):
        # A failed or interrupted Maven step may leave incomplete reports.
        return ["报告不完整"] + ["—"] * (width - 1)


def main():
    print("## 后端验证")
    print("| 模块 | 测试 | 失败 | 错误 | 跳过 | SpotBugs 高 | SpotBugs 中 |")
    print("| --- | ---: | ---: | ---: | ---: | ---: | ---: |")
    for module in ("common", "data", "agent", "service", "web"):
        target = Path(f"agent-invest-{module}/target")
        counts = read_counts(test_counts, target, 4) + read_counts(spotbugs_counts, target, 2)
        print("", module, *counts, "", sep="|")
    print("\n— 表示未取得报告。失败详情和最终结果请查看 Maven 验证步骤。")


if __name__ == "__main__":
    main()
