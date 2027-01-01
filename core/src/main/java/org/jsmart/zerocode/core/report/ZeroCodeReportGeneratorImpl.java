package org.jsmart.zerocode.core.report;

import com.aventstack.extentreports.ExtentReports;
import com.aventstack.extentreports.ExtentTest;
import com.aventstack.extentreports.Status;
import com.aventstack.extentreports.markuputils.CodeLanguage;
import com.aventstack.extentreports.markuputils.ExtentColor;
import com.aventstack.extentreports.markuputils.MarkupHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvParser;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import com.google.inject.Inject;
import com.google.inject.name.Named;
import org.jsmart.zerocode.core.domain.builders.*;
import org.jsmart.zerocode.core.domain.reports.ZeroCodeExecResult;
import org.jsmart.zerocode.core.domain.reports.ZeroCodeReport;
import org.jsmart.zerocode.core.domain.reports.ZeroCodeReportStep;
import org.jsmart.zerocode.core.domain.reports.chart.HighChartColumnHtml;
import org.jsmart.zerocode.core.domain.reports.csv.ZeroCodeCsvReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

import static java.util.Collections.emptyList;
import static java.util.Optional.ofNullable;
import static org.apache.commons.text.StringEscapeUtils.escapeHtml4;
import static org.jsmart.zerocode.core.constants.ZeroCodeReportConstants.*;
import static org.jsmart.zerocode.core.domain.builders.ExtentReportsFactory.getReportName;
import static org.jsmart.zerocode.core.utils.PropertiesProviderUtils.loadCustomZerocodeProperties;

public class ZeroCodeReportGeneratorImpl implements ZeroCodeReportGenerator {
    private static final Logger LOGGER = LoggerFactory.getLogger(ZeroCodeReportGeneratorImpl.class);

    private static String spikeChartFileName;

    java.util.Properties zerocodeProperties = null;

    java.util.Properties getZerocodeProperties() {
        if (zerocodeProperties == null) {
            zerocodeProperties = loadCustomZerocodeProperties();
        }
        return zerocodeProperties;
    }

    String resolveHtmlReportName() {
        String customFileName = getZerocodeProperties().getProperty(REPORT_HTML_FILE_NAME_KEY);
        return (customFileName != null && !customFileName.trim().isEmpty()) ? customFileName : TARGET_FILE_NAME;
    }

    String resolveCsvReportName() {
        String customFileName = getZerocodeProperties().getProperty(REPORT_CSV_FILE_NAME_KEY);
        return (customFileName != null && !customFileName.trim().isEmpty()) ? customFileName : TARGET_FULL_REPORT_CSV_FILE_NAME;
    }

    /**
     * Spike chat is disabled by default
     */
    @Inject(optional = true)
    @Named("report.spike.chart.enabled")
    private boolean spikeChartReportEnabled;

    /**
     * Spike chat is disabled by default
     */
    @Inject(optional = true)
    @Named("interactive.html.report.disabled")
    private boolean interactiveHtmlReportDisabled;

    private final ObjectMapper mapper;

    private List<ZeroCodeReport> treeReports;

    private List<ZeroCodeCsvReport> zeroCodeCsvFlattenedRows;

    private List<ZeroCodeCsvReport> csvRows = new ArrayList<>();

    @Inject
    public ZeroCodeReportGeneratorImpl(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * Gets unique steps from a scenario. In case of retries, the steps have same correlation id and if
     * one of the retries is successful, we include it in the result(not the one which failed).
     * In a normal case(without retry), both PASS and FAIL will be included as usual.
     *
     * @param steps
     * @return
     */
    List<ZeroCodeReportStep> getUniqueSteps(List<ZeroCodeReportStep> steps) {
        Map<String, ZeroCodeReportStep> result = new LinkedHashMap<>();
        steps.forEach(step -> {
            result.merge(step.getCorrelationId(), step,
                    (s1, s2) -> RESULT_PASS.equals(s1.getResult()) ? s1 : s2);
        });
        return new ArrayList<>(result.values());
    }

    @Override
    public void generateExtentReport() {

        if (interactiveHtmlReportDisabled) {
            return;
        }

        ExtentReports extentReports = ExtentReportsFactory.createReportTheme(resolveHtmlReportName());

        linkToSpikeChartIfEnabled();

        treeReports.forEach(thisReport -> {

            thisReport.getResults().forEach(thisScenario -> {
                ExtentTest test = extentReports.createTest(thisScenario.getScenarioName());

                /**
                 * This code checks if the scenario has meta data.
                 * If it does, it iterates through each meta data entry and adds it to
                 * the Extent report as an info label.
                 */
                if (thisScenario.getMeta() != null) {
                    for (Map.Entry<String, List<String>> entry : thisScenario.getMeta().entrySet()) {
                        String key = entry.getKey();
                        List<String> values = entry.getValue();
                        test.info(MarkupHelper.createLabel(key + ": " + String.join(", ", values), ExtentColor.BLUE));
                    }
                }

                // Assign Category
                test.assignCategory(DEFAULT_REGRESSION_CATEGORY); //Super set
                String[] hashTagsArray = optionalCategories(thisScenario.getScenarioName()).toArray(new String[0]);
                if (hashTagsArray.length > 0) {
                    test.assignCategory(hashTagsArray); //Sub categories
                }

                // Assign Authors
                test.assignAuthor(DEFAULT_REGRESSION_AUTHOR); //Super set
                String[] authorsArray = optionalAuthors(thisScenario.getScenarioName()).toArray(new String[0]);
                if (authorsArray.length > 0) {
                    test.assignAuthor(authorsArray); //Sub authors
                }

                List<ZeroCodeReportStep> thisScenarioUniqueSteps = getUniqueSteps(thisScenario.getSteps());
                thisScenarioUniqueSteps.forEach(thisStep -> {
                    test.getModel().setStartTime(utilDateOf(thisStep.getRequestTimeStamp()));
                    test.getModel().setEndTime(utilDateOf(thisStep.getResponseTimeStamp()));

                    final Status testStatus = thisStep.getResult().equals(RESULT_PASS) ? Status.PASS : Status.FAIL;

                    ExtentTest step = test.createNode(thisStep.getName(), TEST_STEP_CORRELATION_ID + " " + thisStep.getCorrelationId());

                    if (testStatus.equals(Status.PASS)) {
                        step.pass(thisStep.getResult());
                    } else {
                        step.info(MarkupHelper.createCodeBlock(thisStep.getOperation() + "\t" + thisStep.getUrl()));
                        step.info(MarkupHelper.createCodeBlock(thisStep.getRequest(), CodeLanguage.JSON));
                        step.info(MarkupHelper.createCodeBlock(thisStep.getResponse(), CodeLanguage.JSON));
                        step.fail(MarkupHelper.createCodeBlock("Reason:\n" + escapeHtml4(thisStep.getAssertions())));
                    }
                    extentReports.flush();
                });

            });

        });
    }

    public void linkToSpikeChartIfEnabled() {

        // ------------------------------------------------
        // If spikeChartFileName is not null,
        // that means it was enabled by one of the runner.
        // (might be disabled by current runner)
        // Then it's good to link it to that spike report.
        // ------------------------------------------------
        if (spikeChartReportEnabled || spikeChartFileName != null) {
            final String reportName = getReportName();

            String linkCodeToTargetSpikeChartHtml =
                    String.format("<code>&nbsp;&nbsp;<a href='%s' style=\"color: #006; background: #ff6;\"> %s </a></code>",
                            spikeChartFileName,
                            LINK_LABEL_NAME);

            ExtentReportsFactory.reportName(reportName + linkCodeToTargetSpikeChartHtml);
        }
    }

    /**
     * @param scenarioName String containing a name of an author
     * @return authors of the test scenario
     */
    protected List<String> optionalAuthors(String scenarioName) {
        return deriveNames(scenarioName, AUTHOR_MARKER_NEW);
    }

    /**
     * @param scenarioName String containing hashtags of a category
     * @return hashtags aka categories of the test scenario
     */
    protected List<String> optionalCategories(String scenarioName) {
        return deriveNames(scenarioName, CATEGORY_MARKER);
    }

    private List<String> deriveNames(String scenarioName, String marker) {
        List<String> nameList = new ArrayList<>();
        for (String thisName : scenarioName.trim().split(" ")) {
            if (thisName.startsWith(marker) && !thisName.startsWith(AUTHOR_MARKER_OLD)) {
                nameList.add(thisName);
            }
            // Depreciated, but still supports. Remove this via a new ticket
            if (thisName.startsWith(AUTHOR_MARKER_OLD)) {
                nameList.add(thisName);
            }
        }
        return nameList;

    }

    protected String onlyScenarioName(String scenarioName) {

        int index = scenarioName.indexOf(AUTHOR_MARKER_OLD);
        if (index == -1) {
            return scenarioName;
        } else {
            return scenarioName.substring(0, index - 1);
        }
    }

    @Override
    public void generateCsvReport() {
        /*
         * Read individual reports for aggregation
         */
        treeReports = readZeroCodeReportsByPath(TARGET_REPORT_DIR);

        /*
         * Generate: CSV report
         */
        zeroCodeCsvFlattenedRows = buildCsvRows();
        generateCsvReport(zeroCodeCsvFlattenedRows);
    }

    @Override
    public void generateHighChartReport() {
        LOGGER.debug("####spikeChartReportEnabled: " + spikeChartReportEnabled);

        /*
         * Generate: Spike Chart using HighChart
         */
        if (spikeChartReportEnabled) {
            HighChartColumnHtml highChartColumnHtml = convertCsvRowsToHighChartData(zeroCodeCsvFlattenedRows);
            generateHighChartReport(highChartColumnHtml);
        }
    }


    private HighChartColumnHtml convertCsvRowsToHighChartData(List<ZeroCodeCsvReport> zeroCodeCsvReportRows) {

        HighChartColumnHtmlBuilder highChartColumnHtmlBuilder = HighChartColumnHtmlBuilder.newInstance()
                .chartSeriesName("Test Results")
                .chartTitleTop("Request Vs Response Delay Chart")
                .textYaxis("Response Delay in Milli Sec")
                .chartTitleTopInABox("Spike Chart ( Milli Seconds )");

        ZeroCodeChartKeyValueArrayBuilder dataArrayBuilder = ZeroCodeChartKeyValueArrayBuilder.newInstance();

        zeroCodeCsvReportRows.forEach(thisRow ->
                dataArrayBuilder.kv(ZeroCodeChartKeyValueBuilder.newInstance()
                        .key(thisRow.getScenarioName() + "->" + thisRow.getStepName())
                        .value(thisRow.getResponseDelayMilliSec())
                        .result(thisRow.getResult())
                        .build())
        );

        highChartColumnHtmlBuilder.testResult(dataArrayBuilder.build());

        return highChartColumnHtmlBuilder.build();

    }

    public void generateHighChartReport(HighChartColumnHtml highChartColumnHtml) {

        HighChartColumnHtmlWriter highChartColumnHtmlWriter = new HighChartColumnHtmlWriter();

        spikeChartFileName = createTimeStampedFileName();

        highChartColumnHtmlWriter.generateHighChart(highChartColumnHtml, spikeChartFileName);
    }

    public void generateCsvReport(List<ZeroCodeCsvReport> zeroCodeCsvReportRows) {

        /*
         * Write to a CSV file
         */
        CsvSchema schema = CsvSchema.builder()
                .setUseHeader(true)
                .addColumn("scenarioName")
                .addColumn("scenarioLoop", CsvSchema.ColumnType.NUMBER)
                .addColumn("stepName")
                .addColumn("stepLoop", CsvSchema.ColumnType.NUMBER)
                .addColumn("correlationId")
                .addColumn("requestTimeStamp")
                .addColumn("responseDelayMilliSec", CsvSchema.ColumnType.NUMBER)
                .addColumn("responseTimeStamp")
                .addColumn("result")
                .addColumn("method")
                // This adds new columns to the CSV schema for each type of meta data.
                .addColumn("metaAuthors")
                .addColumn("metaTickets")
                .addColumn("metaCategories")
                .addColumn("metaOthers")
                .build();

        CsvMapper csvMapper = new CsvMapper();
        csvMapper.enable(CsvParser.Feature.WRAP_AS_ARRAY);

        ObjectWriter writer = csvMapper.writer(schema.withLineSeparator("\n"));
        try {
            writer.writeValue(
                    new File(TARGET_FULL_REPORT_DIR + resolveCsvReportName()),
                    zeroCodeCsvReportRows);

        } catch (IOException e) {
            e.printStackTrace();
            throw new RuntimeException("Exception while Writing full CSV report. Details: " + e);
        }
    }

    public List<ZeroCodeCsvReport> buildCsvRows() {
        /*
         * Map the java list to CsvPojo
         */
        treeReports.forEach(thisReport ->
                thisReport.getResults().forEach(thisResult -> {

                    ZeroCodeCsvReportBuilder csvFileBuilder = ZeroCodeCsvReportBuilder.newInstance();
                    csvFileBuilder.scenarioLoop(thisResult.getLoop());
                    csvFileBuilder.scenarioName(thisResult.getScenarioName());

                    // Add meta information
                    Map<String, List<String>> meta = thisResult.getMeta();
                    if (meta != null) {
                        /**This code retrieves the meta data from the test result. If meta data exists,
                         * it joins the list of values for each meta data type into a comma-separated
                         * string and adds it to the CSV row.**/
                        csvFileBuilder.setMetaAuthors(String.join(", ", meta.getOrDefault("authors", Collections.emptyList())));
                        csvFileBuilder.setMetaTickets(String.join(", ", meta.getOrDefault("tickets", Collections.emptyList())));
                        csvFileBuilder.setMetaCategories(String.join(", ", meta.getOrDefault("categories", Collections.emptyList())));
                        csvFileBuilder.setMetaOthers(String.join(", ", meta.getOrDefault("others", Collections.emptyList())));
                    }

                    thisResult.getSteps().forEach(thisStep -> {
                        csvFileBuilder.stepLoop(thisStep.getLoop());
                        csvFileBuilder.stepName(thisStep.getName());
                        csvFileBuilder.correlationId(thisStep.getCorrelationId());
                        csvFileBuilder.result(thisStep.getResult());
                        csvFileBuilder.method(thisStep.getOperation());
                        csvFileBuilder.requestTimeStamp(thisStep.getRequestTimeStamp().toString());
                        csvFileBuilder.responseTimeStamp(thisStep.getResponseTimeStamp().toString());
                        csvFileBuilder.responseDelayMilliSec(thisStep.getResponseDelay());

                        /*
                         * Add one by one row
                         */
                        csvRows.add(csvFileBuilder.build());

                    });
                })
        );

        return csvRows;
    }

    public List<ZeroCodeReport> readZeroCodeReportsByPath(String reportsFolder) {

        validateReportsFolderAndTheFilesExists(reportsFolder);

        List<String> allEndPointFiles = getAllEndPointFilesFrom(reportsFolder);

        List<ZeroCodeReport> scenarioReports = allEndPointFiles.stream()
                .map(reportJsonFile -> {
                    try {
                        return mapper.readValue(new File(reportJsonFile), ZeroCodeReport.class);
                    } catch (IOException e) {
                        e.printStackTrace();

                        throw new RuntimeException("Exception while deserializing to ZeroCodeReport. Details: " + e);

                    }
                })
                .collect(Collectors.toList());

        for (ZeroCodeReport zeroCodeReport : scenarioReports) {
            for (ZeroCodeExecResult zeroCodeExecResult : zeroCodeReport.getResults()) {
                zeroCodeExecResult.setSteps(getUniqueSteps(zeroCodeExecResult.getSteps()));
            }
        }
        return scenarioReports;
    }


    public static List<String> getAllEndPointFilesFrom(String folderName) {

        File[] files = new File(folderName).listFiles((dir, name) -> {
            return name.endsWith(".json");
        });

        if (files == null || files.length == 0) {

            LOGGER.error("\n\t\t\t************\nNow files were found in folder:{}, hence could not proceed. " +
                    "\n(If this was intentional, then you can safely ignore this error)" +
                    " \n\t\t\t************** \n\n", folderName);
            return emptyList();

        } else {
            return ofNullable(Arrays.asList(files)).orElse(emptyList()).stream()
                    .map(thisFile -> thisFile.getAbsolutePath())
                    .collect(Collectors.toList());
        }
    }

    protected void validateReportsFolderAndTheFilesExists(String reportsFolder) {

        try {
            File[] files = new File(reportsFolder).listFiles((dir, fileName) -> fileName.endsWith(".json"));

            ofNullable(files).orElseThrow(() -> new RuntimeException("Somehow the '" + reportsFolder + "' has got no files."));

        } catch (Exception e) {
            final String message = "\n----------------------------------------------------------------------------------------\n" +
                    "Somehow the '" + reportsFolder + "' is not present or has no report JSON files. \n" +
                    "Possible reasons- \n" +
                    "   1) No tests were activated or made to run via ZeroCode runner. -or- \n" +
                    "   2) You have simply used @RunWith(...) and ignored all tests -or- \n" +
                    "   3) Permission issue to create/write folder/files \n" +
                    "   4) Please fix it by adding/activating at least one test case or fix the file permission issue\n" +
                    "   5) If you are not concerned about reports, you can safely ignore this\n" +
                    "----------------------------------------------------------------------------------------\n";

            // TODO- Can Suppress as this error as this is only related to report. It doesn't hurt or affect the tests at all.
            throw new RuntimeException(message + e);
        }

    }

    @Override
    public void generateTableReport() {
        if (zeroCodeCsvFlattenedRows == null || zeroCodeCsvFlattenedRows.isEmpty()) {
            LOGGER.warn("No CSV rows available — skipping table report generation.");
            return;
        }

        String table = buildTableReportContent(zeroCodeCsvFlattenedRows);

        // --------------------------------------------------------------------------------------
        // This is intentionally commented out here.
        // Let the end-users control/print/log via runPostFinished() lifecycle method [OPTIONAL].
        // Also, at this point, end-users can download or view the .txt report file in "target/"
        // --------------------------------------------------------------------------------------
        // LOGGER.info("\n{}", table);

        String txtFileName = resolveCsvReportName().replace(".csv", ".txt");
        File txtFile = new File(TARGET_FULL_REPORT_DIR + txtFileName);
        try (PrintWriter pw = new PrintWriter(txtFile)) {
            pw.print(table);
        } catch (IOException e) {
            LOGGER.error("Failed to write table report to {}: {}", txtFile.getPath(), e.getMessage());
        }

        LOGGER.info("Tabular .txt report written to: {}", txtFile.getPath());
    }

    String buildTableReportContent(List<ZeroCodeCsvReport> rows) {
        final int FIELDS_COUNT = 5;
        final int PADDING = 2;
        final int SCEN_WIDTH = 48,
                STEP_WIDTH = 25,
                METH_WIDTH = 22,
                RES_WIDTH = 8,
                DELAY_WIDTH = 10;

        String colSepr = "+" + repeat('-', SCEN_WIDTH + PADDING)
                + "+" + repeat('-', STEP_WIDTH + PADDING)
                + "+" + repeat('-', METH_WIDTH + PADDING)
                + "+" + repeat('-', RES_WIDTH + PADDING)
                + "+" + repeat('-', DELAY_WIDTH + PADDING)
                + "+";

        int allFieldWidth = SCEN_WIDTH + STEP_WIDTH + METH_WIDTH + RES_WIDTH + DELAY_WIDTH;
        int innerPlusCount = FIELDS_COUNT - 1;
        int footRepeat = (FIELDS_COUNT * PADDING) + allFieldWidth + innerPlusCount;

        String footSep = "+" + repeat('-', footRepeat) + "+";

        StringBuilder sb = new StringBuilder();
        sb.append(colSepr).append('\n');
        sb.append("| ").append(pad("SCENARIO", SCEN_WIDTH)).append(" | ")
                .append(pad("STEP", STEP_WIDTH)).append(" | ")
                .append(pad("METHOD", METH_WIDTH)).append(" | ")
                .append(pad("RESULT  ", RES_WIDTH)).append(" | ")
                .append(pad("DELAY (ms)", DELAY_WIDTH)).append(" |\n");
        sb.append(colSepr).append('\n');

        int passed = 0, failed = 0;
        double min = Double.MAX_VALUE, max = Double.MIN_VALUE;

        for (ZeroCodeCsvReport row : rows) {
            String scen = trunc(row.getScenarioName(), SCEN_WIDTH);
            String step = trunc(row.getStepName(), STEP_WIDTH);
            String method = trunc(row.getMethod(), METH_WIDTH);
            boolean isPass = RESULT_PASS.equals(row.getResult());
            String resCell = isPass ? "PASSED ✅" : "FAILED ❌";
            double delay = row.getResponseDelayMilliSec() != null ? row.getResponseDelayMilliSec() : 0.0;

            if (isPass) passed++;
            else failed++;
            if (delay < min) min = delay;
            if (delay > max) max = delay;

            sb.append("| ").append(scen).append(" | ")
                    .append(step).append(" | ")
                    .append(method).append(" | ")
                    .append(resCell).append("| ")
                    .append(rpad(delay, DELAY_WIDTH)).append(" |\n");
        }

        String summary = String.format(
                "Total: %d  |  PASSED: %d  |  FAILED: %d  |  Min delay: %s ms  |  Max delay: %s ms",
                rows.size(), passed, failed, fmt(min), fmt(max));

        sb.append(footSep).append('\n');
        sb.append("| ").append(pad(summary, footRepeat - PADDING)).append(" |\n");
        sb.append(footSep).append('\n');

        return sb.toString();
    }

    private static String repeat(char fillChar, int count) {
        char[] arr = new char[count];
        Arrays.fill(arr, fillChar);
        return new String(arr);
    }

    private static String pad(String text, int width) {
        if (text == null) text = "";
        if (text.length() >= width) return text.substring(0, width);
        return text + repeat(' ', width - text.length());
    }

    private static String trunc(String text, int width) {
        if (text == null) text = "";
        text = text.trim();
        if (text.length() <= width) return pad(text, width);
        int keep = width - 3;
        int head = (keep + 1) / 2;
        int tail = keep - head;
        return text.substring(0, head) + "..." + text.substring(text.length() - tail);
    }

    private static String rpad(double value, int width) {
        String text = fmt(value);
        if (text.length() >= width) return text;
        return repeat(' ', width - text.length()) + text;
    }

    private static String fmt(double value) {
        return (value == Math.floor(value) && !Double.isInfinite(value))
                ? String.valueOf((long) value) + ".0"
                : String.valueOf(value);
    }

    private static Date utilDateOf(LocalDateTime localDateTime) {
        return Date.from(localDateTime.atZone(ZoneId.systemDefault()).toInstant());
    }

    private String createTimeStampedFileName() {
        return HIGH_CHART_HTML_FILE_NAME +
                LocalDateTime.now().toString().replace(":", "-") +
                ".html";
    }

}
