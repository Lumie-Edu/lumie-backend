package com.lumie.app.assistant.semantic;

import org.junit.jupiter.api.Tag;
import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;
import static io.cucumber.junit.platform.engine.Constants.GLUE_PROPERTY_NAME;
import static io.cucumber.junit.platform.engine.Constants.PLUGIN_PROPERTY_NAME;

/** One owning suite for both BDD and ATDD; no second label-only execution. */
@Suite
@Tag("integration")
@IncludeEngines("cucumber")
@SelectClasspathResource("features/academy-assistant-semantic-v2")
@ConfigurationParameter(key = GLUE_PROPERTY_NAME, value = "com.lumie.app.assistant.semantic")
@ConfigurationParameter(key = PLUGIN_PROPERTY_NAME, value = "pretty,json:build/reports/semantic-assistant/acceptance.json")
public class SemanticAssistantAcceptanceTest {}
