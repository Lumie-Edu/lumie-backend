package com.lumie.app.chatbot.semantic;

import io.cucumber.spring.CucumberContextConfiguration;

@org.springframework.boot.test.context.SpringBootTest(classes = com.lumie.app.LumieApplication.class,
        webEnvironment = org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT)
@CucumberContextConfiguration
public class SemanticAcceptanceConfiguration extends SemanticApiTestBase {}
