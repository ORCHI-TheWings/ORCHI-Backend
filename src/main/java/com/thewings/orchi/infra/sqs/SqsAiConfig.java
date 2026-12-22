package com.thewings.orchi.infra.sqs;

import com.thewings.orchi.jobs.JobService;
import com.thewings.orchi.jobs.spi.JobInputSource;
import com.thewings.orchi.jobs.transport.JobEventCodec;
import com.thewings.orchi.jobs.transport.JobEventConsumer;
import com.thewings.orchi.jobs.transport.JobQueue;
import com.thewings.orchi.jobs.transport.JobRequestFactory;
import com.thewings.orchi.jobs.transport.OutboxRelay;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import tools.jackson.databind.ObjectMapper;

/**
 * Configures {@link AiProperties} binding and, only when {@code orchi.ai.enabled=true}, wires the
 * AWS SDK v2 {@link SqsClient}, {@link SqsJobQueue}, outbox relay, event consumer and watchdog
 * runners (Contracts C8, SG17).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AiProperties.class)
public class SqsAiConfig {

  /** Active SQS transport and background runners registered only when {@code orchi.ai.enabled}. */
  @Configuration(proxyBeanMethods = false)
  @ConditionalOnProperty(prefix = "orchi.ai", name = "enabled", havingValue = "true")
  public static class EnabledTransportConfig {

    /** Creates the AWS SDK v2 {@link SqsClient} targeting {@code orchi.ai.sqs.endpoint}. */
    @Bean(destroyMethod = "close")
    public SqsClient sqsClient(AiProperties properties) {
      AiProperties.Sqs sqs = properties.sqs();
      return SqsClient.builder()
          .endpointOverride(sqs.endpoint())
          .region(Region.of(sqs.region()))
          .credentialsProvider(
              StaticCredentialsProvider.create(
                  AwsBasicCredentials.create(sqs.accessKey(), sqs.secretKey())))
          .overrideConfiguration(
              ClientOverrideConfiguration.builder()
                  .apiCallTimeout(sqs.apiCallTimeout())
                  .apiCallAttemptTimeout(sqs.apiCallAttemptTimeout())
                  .build())
          .build();
    }

    /** Creates the {@link JobQueue} backed by {@code sqsClient}. */
    @Bean
    public JobQueue jobQueue(SqsClient sqsClient, AiProperties properties) {
      return new SqsJobQueue(sqsClient, properties.queues());
    }

    /** Creates the {@link JobRequestFactory} for the configured route and storage bucket. */
    @Bean
    public JobRequestFactory jobRequestFactory(
        List<JobInputSource> inputSources,
        ObjectMapper objectMapper,
        AiProperties properties,
        @Value("${orchi.storage.bucket:orchi}") String storageBucket) {
      return new JobRequestFactory(inputSources, objectMapper, properties.route(), storageBucket);
    }

    /** Creates the {@link OutboxRelay} that publishes unpublished outbox entries. */
    @Bean
    public OutboxRelay outboxRelay(
        NamedParameterJdbcTemplate jdbc,
        PlatformTransactionManager transactionManager,
        JobRequestFactory requestFactory,
        JobQueue jobQueue,
        JobService jobService,
        Clock clock,
        AiProperties properties) {
      return new OutboxRelay(
          jdbc,
          transactionManager,
          requestFactory,
          jobQueue,
          jobService,
          clock,
          properties.relayBackoffInitial(),
          properties.relayBackoffMax());
    }

    /** Creates the {@link JobEventConsumer} that polls and applies worker events. */
    @Bean
    public JobEventConsumer jobEventConsumer(
        JobQueue jobQueue, JobEventCodec codec, JobService jobService, AiProperties properties) {
      return new JobEventConsumer(jobQueue, codec, jobService, properties.eventWait());
    }

    /** Schedules periodic {@link OutboxRelay#relayOnce()} execution. */
    @Bean
    public AiOutboxRelayScheduler aiOutboxRelayScheduler(
        OutboxRelay relay, AiProperties properties) {
      return new AiOutboxRelayScheduler(relay, properties.relayInterval());
    }

    /** Runs the dedicated single-threaded {@link JobEventConsumer} loop. */
    @Bean
    public AiEventConsumerRunner aiEventConsumerRunner(JobEventConsumer consumer) {
      return new AiEventConsumerRunner(consumer);
    }

    /** Schedules periodic {@link JobService#sweep(java.time.Instant)} execution. */
    @Bean
    public AiJobWatchdogScheduler aiJobWatchdogScheduler(
        JobService jobService, Clock clock, AiProperties properties) {
      return new AiJobWatchdogScheduler(jobService, clock, properties.watchdogInterval());
    }
  }
}
