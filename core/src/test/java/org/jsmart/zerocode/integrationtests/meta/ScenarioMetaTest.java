package org.jsmart.zerocode.integrationtests.meta;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsmart.zerocode.core.di.provider.ObjectMapperProvider;
import org.jsmart.zerocode.core.domain.Scenario;
import org.jsmart.zerocode.core.domain.Scenarios;
import org.jsmart.zerocode.core.domain.reports.ZeroCodeExecResult;
import org.jsmart.zerocode.core.domain.reports.ZeroCodeReport;
import org.jsmart.zerocode.core.runner.ZeroCodePackageRunner;
import org.jsmart.zerocode.core.runner.ZeroCodeUnitRunner;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static java.util.Arrays.asList;
import static java.util.Collections.singletonList;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.jsmart.zerocode.core.constants.ZeroCodeReportConstants.TARGET_REPORT_DIR;

/**
 * Verifies that the "meta" section of a scenario reaches the report of that scenario only.
 * The steps have no url (echo steps), hence no mock server is needed.
 */
public class ScenarioMetaTest {

    private final ObjectMapper mapper = new ObjectMapperProvider().get();

    @RunWith(ZeroCodePackageRunner.class)
    @Scenarios({
            @Scenario("integration_test_files/meta/meta_alice_test.json"),
            @Scenario("integration_test_files/meta/no_meta_test.json"),
            @Scenario("integration_test_files/meta/meta_parameterized_test.json"),
            @Scenario("integration_test_files/meta/meta_bob_test.json")
    })
    public static class MetaSuite {
    }

    @RunWith(ZeroCodeUnitRunner.class)
    @FixMethodOrder(MethodSorters.NAME_ASCENDING)
    public static class JUnitTestAfterScenarioWithMeta {

        @Test
        @Scenario("integration_test_files/meta/meta_alice_test.json")
        public void test1_scenarioWithMeta() {
        }

        @Test
        public void test2_plainJUnitTest() {
        }
    }

    @Test
    public void testSuite_eachScenarioReportsItsOwnMeta() throws Exception {
        runAndVerifyPassed(MetaSuite.class, 4);

        ZeroCodeExecResult alice = readLatestResults("Meta - scenario by Alice").get(0);
        assertThat(alice.getMeta().get("authors"), is(singletonList("Alice")));
        assertThat(alice.getMeta().get("tickets"), is(singletonList("ISSUE-207")));
        assertThat(alice.getMeta().get("categories"), is(asList("sit1", "sit2")));

        ZeroCodeExecResult bob = readLatestResults("Meta - scenario by Bob").get(0);
        assertThat(bob.getMeta().get("authors"), is(singletonList("Bob")));
        assertThat(bob.getMeta().get("tickets"), is(singletonList("GT-312")));
    }

    @Test
    public void testSuite_parameterizedScenarioReportsMetaForEachParameter() throws Exception {
        runAndVerifyPassed(MetaSuite.class, 4);

        List<ZeroCodeExecResult> results = readLatestResults("Meta - parameterized scenario by Carol");

        assertThat(results.size(), is(2));
        assertThat(results.get(0).getMeta().get("authors"), is(singletonList("Carol")));
        assertThat(results.get(1).getMeta().get("authors"), is(singletonList("Carol")));
    }

    @Test
    public void testSuite_scenarioWithoutMetaReportsNoMeta() throws Exception {
        runAndVerifyPassed(MetaSuite.class, 4);

        assertThat(readLatestResults("Meta - scenario without meta").get(0).getMeta(), is(nullValue()));
    }

    @Test
    public void testPlainJUnitTest_doesNotReportMetaOfThePreviousScenario() throws Exception {
        runAndVerifyPassed(JUnitTestAfterScenarioWithMeta.class, 2);

        assertThat(readLatestResults("ScenarioMetaTest_JUnitTestAfterScenarioWithMeta").get(0).getMeta(), is(nullValue()));
    }

    private void runAndVerifyPassed(Class<?> testClass, int expectedRunCount) {
        Result result = JUnitCore.runClasses(testClass);

        assertThat(result.getFailures().toString(), result.wasSuccessful(), is(true));
        assertThat(result.getRunCount(), is(expectedRunCount));
    }

    private List<ZeroCodeExecResult> readLatestResults(String reportName) throws IOException {
        File[] reports = new File(TARGET_REPORT_DIR)
                .listFiles((dir, fileName) -> fileName.contains(reportName) && fileName.endsWith(".json"));

        File latestReport = Arrays.stream(reports)
                .max(Comparator.comparingLong(File::lastModified))
                .orElseThrow(() -> new AssertionError("No report was found for: " + reportName));

        return mapper.readValue(latestReport, ZeroCodeReport.class).getResults();
    }
}
