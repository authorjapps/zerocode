package org.jsmart.zerocode.core.engine.preprocessor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.inject.AbstractModule;
import jakarta.inject.Inject;
import org.jsmart.zerocode.core.di.main.ApplicationMainModule;
import org.jsmart.zerocode.core.di.provider.CsvParserProvider;
import org.jsmart.zerocode.core.domain.ScenarioSpec;
import org.jsmart.zerocode.core.domain.Step;
import org.jsmart.zerocode.core.guice.ZeroCodeGuiceTestRule;
import org.jsmart.zerocode.core.utils.SmartUtils;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ExpectedException;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

public class ZeroCodeParameterizedProcessorImplTest {
    @Rule
    public ZeroCodeGuiceTestRule guiceRule = new ZeroCodeGuiceTestRule(this, ZeroCodeParameterizedProcessorImplTest.ZeroCodeTestModule.class);

    @Rule
    public ExpectedException expectedException = ExpectedException.none();

    public static class ZeroCodeTestModule extends AbstractModule {
        @Override
        protected void configure() {
            ApplicationMainModule applicationMainModule = new ApplicationMainModule("config_hosts_test.properties");
            install(applicationMainModule);
        }
    }

    @Inject
    SmartUtils smartUtils;

    @Inject
    private ObjectMapper mapper;

    @Inject
    private CsvParserProvider csvParser;


    private ZeroCodeParameterizedProcessorImpl parameterizedProcessor;

    @Before
    public void setUp() {
        parameterizedProcessor = new ZeroCodeParameterizedProcessorImpl(mapper, csvParser);
    }

    @Test
    public void testProcessParameterized_wrongDsl() throws Exception {
        String jsonDocumentAsString = smartUtils
                .getJsonDocumentAsString("unit_test_files/engine_unit_test_jsons/12_scenario_parameterized_wrong_dsl.json");
        ScenarioSpec scenarioSpec = mapper.readValue(jsonDocumentAsString, ScenarioSpec.class);

        expectedException.expectMessage("Scenario spec was invalid. Please check the DSL format");
        ScenarioSpec scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 0);
    }

    @Test
    public void testProcessParameterized_values() throws Exception {
        String jsonDocumentAsString = smartUtils
                .getJsonDocumentAsString("unit_test_files/engine_unit_test_jsons/10_scenario_parameterized_values.json");
        ScenarioSpec scenarioSpec = mapper.readValue(jsonDocumentAsString, ScenarioSpec.class);

        ScenarioSpec scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 0);
        assertThat(scenarioSpecResolved.getSteps().get(0).getUrl(), is("/anUrl/hello"));

        scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 1);
        assertThat(scenarioSpecResolved.getSteps().get(0).getUrl(), is("/anUrl/123"));

    }

    @Test
    public void testProcessParameterized_csv() throws Exception {
        String jsonDocumentAsString = smartUtils
                .getJsonDocumentAsString("unit_test_files/engine_unit_test_jsons/11.1_scenario_parameterized_csv.json");
        ScenarioSpec scenarioSpec = mapper.readValue(jsonDocumentAsString, ScenarioSpec.class);

        ScenarioSpec scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 0);
        assertThat(scenarioSpecResolved.getSteps().get(0).getUrl(), is("/anUrl/1/2"));
        assertThat(scenarioSpecResolved.getSteps().get(0).getAssertions().get("status").asInt(), is(200));

        scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 1);
        assertThat(scenarioSpecResolved.getSteps().get(0).getUrl(), is("/anUrl/11/22"));
        assertThat(scenarioSpecResolved.getSteps().get(0).getAssertions().get("status").asInt(), is(400));

    }

    @Test
    public void testProcessParameterized_csv_with_named_random() throws Exception {
        String jsonDocumentAsString = smartUtils
                .getJsonDocumentAsString("unit_test_files/engine_unit_test_jsons/11.2_scenario_parameterized_csv_with_named_random.json");
        ScenarioSpec scenarioSpec = mapper.readValue(jsonDocumentAsString, ScenarioSpec.class);

        ScenarioSpec scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 0);
        Step step = scenarioSpecResolved.getSteps().get(0);
        assertThat(step.getUrl(), is("/anUrl/${RANDOM.NUMBER}/${RANDOM.NUMBER}"));
        JsonNode queryParams = step.getRequest().get("queryParams");
        assertThat(queryParams.get("id1"), is(queryParams.get("id2")));
        assertThat(queryParams.get("addressId1"), is(queryParams.get("addressId2")));
        assertThat(scenarioSpecResolved.getSteps().get(0).getAssertions().get("status").asInt(), is(200));

        scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 1);
        assertThat(scenarioSpecResolved.getSteps().get(0).getUrl(), is("/anUrl/11/22"));
        assertThat(scenarioSpecResolved.getSteps().get(0).getAssertions().get("status").asInt(), is(400));
    }

    @Test
    public void testProcessParameterized_csv_with_headers() throws Exception {
        String jsonDocumentAsString = smartUtils
                .getJsonDocumentAsString("unit_test_files/engine_unit_test_jsons/11.3_scenario_parameterized_csv_with_headers.json");
        ScenarioSpec scenarioSpec = mapper.readValue(jsonDocumentAsString, ScenarioSpec.class);

        ScenarioSpec scenarioSpecResolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 0);
        
        
        assertThat(scenarioSpecResolved.getSteps().get(0).getUrl(), is("/users/1"));
        assertThat(scenarioSpecResolved.getSteps().get(0).getRequest().get("body").get("name").asText(), is("octocat"));
    }

    @Test
    public void testProcessParameterized_csv_with_double_brace_headers() throws Exception {
        String json = "{\"steps\":[{\"name\":\"get_user\",\"url\":\"/users/{{PARAM.id}}/{{0}}\",\"request\":{\"body\":{\"name\":\"{{PARAM.name}}\"}},\"assertions\":{\"status\":\"{{PARAM.status}}\"}}],\"parameterized\":{\"withHeaders\":true,\"csvSource\":[\"id,name,status\",\"1,octocat,200\"]}}";
        ScenarioSpec scenarioSpec = mapper.readValue(json, ScenarioSpec.class);

        ScenarioSpec resolved = parameterizedProcessor.resolveParameterized(scenarioSpec, 0);

        assertThat(resolved.getSteps().get(0).getUrl(), is("/users/1/1"));
        assertThat(resolved.getSteps().get(0).getRequest().get("body").get("name").asText(), is("octocat"));
        assertThat(resolved.getSteps().get(0).getAssertions().get("status").asInt(), is(200));
    }

   @Test
   public void testProcessParameterized_csv_with_invalid_header_throws_exception() throws Exception {
        String jsonDocumentAsString = smartUtils
                .getJsonDocumentAsString("unit_test_files/engine_unit_test_jsons/11.4_scenario_parameterized_csv_with_invalid_header.json");
        ScenarioSpec scenarioSpec = mapper.readValue(jsonDocumentAsString, ScenarioSpec.class);

        
        try {
            parameterizedProcessor.resolveParameterized(scenarioSpec, 0);

            org.junit.Assert.fail("Expected RuntimeException was not thrown for missing CSV header");
            
        } catch (RuntimeException ex) {
            org.junit.Assert.assertTrue("Exception message should contain the missing column name", 
                    ex.getMessage().contains("The column 'typoHere' does not exist"));

            org.junit.Assert.assertTrue("Message should contain the available headers", 
                    ex.getMessage().contains("Available headers are: [id, name]."));
        }
    }

    @Test
    public void testProcessParameterized_csv_with_invalid_double_brace_header_throws_exception() throws Exception {
        String json = "{\"steps\":[{\"name\":\"get_user\",\"url\":\"/users/{{PARAM.typoHere}}\"}],\"parameterized\":{\"withHeaders\":true,\"csvSource\":[\"id,name\",\"1,octocat\"]}}";
        ScenarioSpec scenarioSpec = mapper.readValue(json, ScenarioSpec.class);

        try {
            parameterizedProcessor.resolveParameterized(scenarioSpec, 0);
            org.junit.Assert.fail("Expected RuntimeException was not thrown for missing CSV header");
        } catch (RuntimeException ex) {
            org.junit.Assert.assertTrue(ex.getMessage().contains("The column 'typoHere' does not exist"));
            org.junit.Assert.assertTrue(ex.getMessage().contains("Available headers are: [id, name]."));
        }
    }

    @Test
    public void testProcessParameterized_keepsMeta() throws Exception {
        String meta = "\"meta\": {\"authors\": [\"Carol\"]}";
        ScenarioSpec values = mapper.readValue("{\"parameterized\": {\"valueSource\": [\"hello\"]}, " + meta + "}", ScenarioSpec.class);
        ScenarioSpec csv = mapper.readValue("{\"parameterized\": {\"csvSource\": [\"1, 2\"]}, " + meta + "}", ScenarioSpec.class);

        assertThat(parameterizedProcessor.resolveParameterized(values, 0).getMeta().get("authors").get(0), is("Carol"));
        assertThat(parameterizedProcessor.resolveParameterized(csv, 0).getMeta().get("authors").get(0), is("Carol"));
    }
}
