package com.thewings.orchi.common.web;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.deser.std.StdScalarDeserializer;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * JSON form of request and response times.
 *
 * <p>A time in a request body is an {@link OffsetDateTime} written as an ISO 8601 string with an
 * offset ({@code 2026-11-05T18:00:00+09:00} or {@code ...Z}); a string without an offset or a
 * number is rejected, which makes the request a {@code 400}. The parsed value is normalized to UTC.
 * Every {@link OffsetDateTime} in a response is written in UTC with {@code Z}, the same form as an
 * {@link java.time.Instant}.
 */
@Configuration(proxyBeanMethods = false)
public class ApiTimeJsonConfig {

  /** Returns the module that Spring Boot adds to the application JSON mapper. */
  @Bean
  public JacksonModule apiTimeModule() {
    return new SimpleModule("orchi-api-time")
        .addDeserializer(OffsetDateTime.class, new OffsetRequiredDeserializer())
        .addSerializer(OffsetDateTime.class, new UtcSerializer());
  }

  /** Parses ISO 8601 date-times that have an offset and nothing else. */
  static final class OffsetRequiredDeserializer extends StdScalarDeserializer<OffsetDateTime> {

    OffsetRequiredDeserializer() {
      super(OffsetDateTime.class);
    }

    @Override
    public OffsetDateTime deserialize(JsonParser parser, DeserializationContext context) {
      if (!parser.hasToken(JsonToken.VALUE_STRING)) {
        return (OffsetDateTime) context.handleUnexpectedToken(OffsetDateTime.class, parser);
      }
      String text = parser.getString();
      try {
        return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC);
      } catch (DateTimeParseException exception) {
        return (OffsetDateTime)
            context.handleWeirdStringValue(
                OffsetDateTime.class,
                text,
                "expected an ISO 8601 date-time with an offset, such as 2026-11-05T18:00:00+09:00");
      }
    }
  }

  /** Writes the instant of the value in UTC. */
  static final class UtcSerializer extends StdSerializer<OffsetDateTime> {

    UtcSerializer() {
      super(OffsetDateTime.class);
    }

    @Override
    public void serialize(
        OffsetDateTime value, JsonGenerator generator, SerializationContext context) {
      generator.writeString(value.toInstant().toString());
    }
  }
}
