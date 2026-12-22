package com.thewings.orchi.notation.recognition;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Enables {@link RecognitionResultProperties} binding for recognition result loading. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RecognitionResultProperties.class)
public class RecognitionResultConfig {}
