package com.thewings.orchi.practice;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Enables {@link PracticeProperties} binding for the practice module. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PracticeProperties.class)
public class PracticeConfig {}
