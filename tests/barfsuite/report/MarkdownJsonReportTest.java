package barfsuite.report;

import barfsuite.core.Bytes;
import barfsuite.core.HttpMessage;
import barfsuite.core.HttpService;
import barfsuite.core.Issue;
import barfsuite.testkit.Expect;
import barfsuite.testkit.Harness;

import java.util.List;

/**
 * Tests the Markdown and JSON report formats: the Markdown layout (title, meta,
 * a summary per severity, a section per issue), and the JSON shape staying
 * stable - every issue carrying the same fixed fields in the same order, with
 * null or empty placeholders when a finding has no parameter or evidence.
 */
public final class MarkdownJsonReportTest {

    private static Issue withEvidence() {
        return Issue.builder("SQL injection").high().certain().service(HttpService.parse("http://app.example/"))
                .path("/search").param("q").detail("The search box concatenates input into a query.")
                .background("SQL injection lets an attacker read the database.")
                .remediation("Use parameterised queries.").cwe(89).evidence("syntax error near ''")
                .request(new HttpMessage(Bytes.bytes("GET /search?q=x HTTP/1.1\r\nHost: app.example\r\n\r\n")))
                .response(new HttpMessage(Bytes.bytes("HTTP/1.1 500 Server Error\r\n\r\nsyntax error near ''")))
                .build();
    }

    /** A finding with no parameter and no evidence, the case the formats must not trip on. */
    private static Issue bare() {
        return Issue.builder("Cookie without HttpOnly").low().firm().service(HttpService.parse("http://app.example/"))
                .path("/").detail("A session cookie is set without HttpOnly.").build();
    }

    private static List<Issue> issues() { return List.of(withEvidence(), bare()); }

    public void run() {
        Harness.suite("markdown and json reports");

        Harness.test("markdown has the title, meta, a summary per severity and a section per issue", () -> {
            String md = Report.markdown(issues(), new Report.Options());
            Expect.isTrue(md.startsWith("# Barf Suite Scanner Report\n"), "the title opens the report");
            Expect.isTrue(md.contains(" issues - Barf Suite "), "the meta line counts issues and names the tool");
            Expect.isTrue(md.contains("## Summary\n\n| Severity | Issues |\n"), "a summary table per severity");
            Expect.isTrue(md.contains("| High | 1 |"), "one High");
            Expect.isTrue(md.contains("| Low | 1 |"), "one Low");
            Expect.isTrue(md.contains("## Issues"), "an issues section");
            Expect.isTrue(md.contains("### 1. SQL injection"), "each issue numbered by title");
            Expect.isTrue(md.contains("- Severity: **High**"), "severity in the issue section");
            Expect.isTrue(md.contains("- Confidence: Certain"), "confidence in the issue section");
            Expect.isTrue(md.contains("- Host: http://app.example"), "the host");
            Expect.isTrue(md.contains("- Path: /search"), "the path");
            Expect.isTrue(md.contains("- Parameter: `q`"), "the parameter");
            Expect.isTrue(md.contains("- CWE: 89"), "the CWE when there is one");
            Expect.isTrue(md.contains("**Summary.** The search box"), "the detail");
            Expect.isTrue(md.contains("**Issue background.** SQL injection lets"), "the background");
            Expect.isTrue(md.contains("**Issue remediation.** Use parameterised"), "the remediation");
            Expect.isTrue(md.contains("**Evidence:**\n\n````\nsyntax error near ''\n````"), "evidence in a fenced block");
        });

        Harness.test("markdown copes with a finding that has no parameter and no evidence", () -> {
            String md = Report.markdown(issues(), new Report.Options());
            Expect.isTrue(md.contains("### 2. Cookie without HttpOnly"), "the bare issue has its section");
            String section = md.substring(md.indexOf("### 2."));
            Expect.isFalse(section.contains("- Parameter:"), "no parameter line when there is none");
            Expect.isFalse(section.contains("**Evidence:**"), "no evidence block when there is none");
            Expect.isTrue(section.contains("- Path: /") && section.contains("**Summary.** A session cookie"),
                    "the rest of the section is intact");
        });

        Harness.test("markdown honours the choices the wizard passes on", () -> {
            Report.Options o = new Report.Options();
            o.detail = false; o.background = false; o.remediation = false;
            String md = Report.markdown(List.of(withEvidence()), o);
            Expect.isFalse(md.contains("**Summary.**"), "detail left out when unticked");
            Expect.isFalse(md.contains("**Issue background.**"), "background left out when unticked");
            Expect.isTrue(md.contains("**Evidence:**"), "evidence is always kept");
            // A false positive is left out until asked for, as in every format.
            Issue fp = bare();
            fp.setFalsePositive(true);
            Report.Options o2 = new Report.Options();
            Expect.equal(Report.markdown(List.of(withEvidence(), fp), o2).contains("Cookie without HttpOnly"), false,
                    "false positives left out by default");
            o2.falsePositives = true;
            String with = Report.markdown(List.of(withEvidence(), fp), o2);
            Expect.isTrue(with.contains("Cookie without HttpOnly"), "included when asked");
            Expect.isTrue(with.contains("| False positive | 1 |"), "its summary row appears");
            Expect.isTrue(with.contains("- Severity: **False positive**"), "its severity is named");
        });

        Harness.test("json carries meta and every issue with the same fixed fields, in order", () -> {
            String json = Report.json(issues(), new Report.Options());
            Expect.isTrue(json.startsWith("{\n  \"meta\": {\"generatedAt\": \""), "meta opens the file");
            Expect.isTrue(json.contains("\"tool\": \"Barf Suite\""), "the tool is named");
            Expect.isTrue(json.contains("\"version\": \""), "the version is there");
            Expect.isTrue(json.contains("\"count\": 2"), "the count is there");
            Expect.isTrue(json.contains("\"issues\": ["), "an issues array");
            // The stable shape: the fields of the first issue, exactly and in order.
            String first = "    {\"id\": 1, \"severity\": \"High\", \"confidence\": \"Certain\", \"name\": \"SQL injection\","
                    + " \"path\": \"/search\", \"param\": \"q\", \"evidence\": \"syntax error near ''\","
                    + " \"summary\": \"The search box concatenates input into a query.\"}";
            Expect.isTrue(json.contains(first), "the first issue's fields are fixed and ordered");
            Expect.isTrue(json.contains("\"id\": 2, \"severity\": \"Low\", \"confidence\": \"Firm\""), "the second issue is numbered on");
        });

        Harness.test("json uses null and empty string when a finding has no parameter or evidence", () -> {
            String json = Report.json(List.of(bare()), new Report.Options());
            Expect.isTrue(json.contains("\"param\": null"), "no parameter is null");
            Expect.isTrue(json.contains("\"evidence\": \"\""), "no evidence is an empty string");
            String bare = "    {\"id\": 1, \"severity\": \"Low\", \"confidence\": \"Firm\", \"name\": \"Cookie without HttpOnly\","
                    + " \"path\": \"/\", \"param\": null, \"evidence\": \"\","
                    + " \"summary\": \"A session cookie is set without HttpOnly.\"}";
            Expect.isTrue(json.contains(bare), "the bare issue keeps the full fixed field set");
        });

        Harness.test("json escapes text and honours the false-positive choice", () -> {
            Issue quoted = Issue.builder("Header \"injection\" \\ odd").medium().tentative()
                    .service(HttpService.parse("http://app.example/")).path("/x").evidence("ev \"quoted\"")
                    .build();
            String json = Report.json(List.of(quoted), new Report.Options());
            Expect.isTrue(json.contains("\"name\": \"Header \\\"injection\\\" \\\\ odd\""), "quotes and backslashes escaped");
            Expect.isTrue(json.contains("\"evidence\": \"ev \\\"quoted\\\"\""), "evidence escaped too");
            Report.Options o = new Report.Options();
            Issue fp = withEvidence();
            fp.setFalsePositive(true);
            Expect.isFalse(Report.json(List.of(withEvidence(), fp), o).contains("False positive"), "left out by default");
            o.falsePositives = true;
            Expect.isTrue(Report.json(List.of(withEvidence(), fp), o).contains("\"severity\": \"False positive\""),
                    "its severity is named when included");
        });

        Harness.test("an empty choice still produces valid meta and an empty array", () -> {
            Report.Options o = new Report.Options();
            o.types = java.util.Set.of("Nothing matches this");
            String json = Report.json(issues(), o);
            Expect.isTrue(json.contains("\"count\": 0") && json.contains("\"issues\": []"), "an empty issues array");
            String md = Report.markdown(issues(), o);
            Expect.isTrue(md.contains("No issues were included in this report."), "markdown says so too");
        });
    }
}
