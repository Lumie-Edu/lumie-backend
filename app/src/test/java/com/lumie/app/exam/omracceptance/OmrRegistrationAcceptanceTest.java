package com.lumie.app.exam.omracceptance;

import org.junit.jupiter.api.Tag;
import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeEngines;
import org.junit.platform.suite.api.SelectClasspathResource;
import org.junit.platform.suite.api.Suite;

@Suite
@Tag("bdd")
@IncludeEngines("cucumber")
@SelectClasspathResource("features/omr-registration")
@ConfigurationParameter(key = "cucumber.glue", value = "com.lumie.app.exam.omracceptance")
@ConfigurationParameter(key = "cucumber.object-factory", value = "io.cucumber.core.backend.DefaultObjectFactory")
@ConfigurationParameter(key = "cucumber.plugin", value = "pretty,json:build/reports/cucumber/omr-registration.json")
class OmrRegistrationAcceptanceTest {
}
