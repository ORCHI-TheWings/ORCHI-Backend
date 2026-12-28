package com.thewings.orci.infra.title;

import com.thewings.orci.score.title.TitleReader;
import java.net.http.HttpClient;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** Configures the {@link TitleReader} that calls the title recognition API of the AI server. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TitleProperties.class)
public class TitleReaderConfig {

  /**
   * Creates the reader. HTTP/1.1 is fixed because the AI server is a plain uvicorn process, which
   * does not take the HTTP/2 upgrade a default client offers over cleartext.
   */
  @Bean
  public TitleReader titleReader(TitleProperties properties, ObjectMapper objectMapper) {
    HttpClient client =
        HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(properties.timeout())
            .build();
    return new HttpTitleReader(properties, client, objectMapper);
  }
}
