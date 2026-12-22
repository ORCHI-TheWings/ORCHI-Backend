package com.thewings.orchi.support;

import com.thewings.orchi.infra.sqs.AiProperties;
import com.thewings.orchi.infra.sqs.SqsJobQueue;
import com.thewings.orchi.jobs.transport.QueueRole;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.GetQueueAttributesRequest;
import software.amazon.awssdk.services.sqs.model.GetQueueUrlRequest;
import software.amazon.awssdk.services.sqs.model.PurgeQueueRequest;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/**
 * Shared ElasticMQ Testcontainer support for SQS integration tests (AT-78 through AT-81).
 *
 * <p>Starts a single {@value #ELASTICMQ_IMAGE} container lazily on first use with the test queue
 * configuration ({@code elasticmq/elasticmq-test.conf}), leaving tests that do not reference this
 * class (such as AT-82) completely free of any queue container.
 */
public final class QueueTestSupport {

  /** Pinned ElasticMQ native image matching {@code compose.ai-local.yaml}. */
  public static final String ELASTICMQ_IMAGE = "softwaremill/elasticmq-native:1.7.1";

  /** Container SQS port exposed by ElasticMQ. */
  public static final int SQS_PORT = 9324;

  /** Default test queue names matching {@code application.yml} and {@code elasticmq-test.conf}. */
  public static final AiProperties.Queues DEFAULT_QUEUES =
      new AiProperties.Queues(
          "orchi-restoration-requests", "orchi-recognition-requests", "orchi-job-events");

  private static volatile GenericContainer<?> container;

  private QueueTestSupport() {}

  /** Returns the running ElasticMQ container, starting it lazily on first access. */
  @SuppressWarnings("resource")
  public static GenericContainer<?> container() {
    GenericContainer<?> running = container;
    if (running != null) {
      return running;
    }
    synchronized (QueueTestSupport.class) {
      if (container == null) {
        GenericContainer<?> created =
            new GenericContainer<>(DockerImageName.parse(ELASTICMQ_IMAGE))
                .withExposedPorts(SQS_PORT)
                .withCopyFileToContainer(
                    MountableFile.forClasspathResource("elasticmq/elasticmq-test.conf"),
                    "/opt/elasticmq.conf")
                .waitingFor(Wait.forLogMessage(".*ElasticMQ server.*started.*", 1));
        created.start();
        container = created;
      }
      return container;
    }
  }

  /** Returns the mapped HTTP endpoint of the running ElasticMQ test container. */
  public static URI endpoint() {
    GenericContainer<?> running = container();
    return URI.create("http://" + running.getHost() + ":" + running.getMappedPort(SQS_PORT));
  }

  /** Registers {@code orchi.ai.sqs.*} properties pointing at the running ElasticMQ container. */
  public static void registerProperties(DynamicPropertyRegistry registry) {
    Objects.requireNonNull(registry, "registry");
    registry.add("orchi.ai.sqs.endpoint", () -> endpoint().toString());
    registry.add("orchi.ai.sqs.region", () -> "us-east-1");
    registry.add("orchi.ai.sqs.access-key", () -> "x");
    registry.add("orchi.ai.sqs.secret-key", () -> "x");
  }

  /** Builds an AWS SDK v2 {@link SqsClient} targeting the running ElasticMQ container. */
  public static SqsClient sqsClient() {
    return sqsClient(endpoint());
  }

  /** Builds an AWS SDK v2 {@link SqsClient} targeting {@code endpoint}. */
  public static SqsClient sqsClient(URI endpoint) {
    Objects.requireNonNull(endpoint, "endpoint");
    return SqsClient.builder()
        .endpointOverride(endpoint)
        .region(Region.US_EAST_1)
        .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("x", "x")))
        .overrideConfiguration(
            ClientOverrideConfiguration.builder()
                .apiCallAttemptTimeout(Duration.ofSeconds(5))
                .apiCallTimeout(Duration.ofSeconds(10))
                .build())
        .build();
  }

  /** Creates an {@link SqsJobQueue} bound to the three default test queues. */
  public static SqsJobQueue jobQueue(SqsClient client) {
    return new SqsJobQueue(client, DEFAULT_QUEUES);
  }

  /** Resolves the SQS URL of {@code role} from {@code client}. */
  public static String queueUrl(SqsClient client, QueueRole role) {
    String queueName = DEFAULT_QUEUES.asRoleMap().get(role);
    return client.getQueueUrl(GetQueueUrlRequest.builder().queueName(queueName).build()).queueUrl();
  }

  /** Purges all three test queues so each test starts with clean queues. */
  public static void purgeAll(SqsClient client) {
    for (QueueRole role : QueueRole.values()) {
      client.purgeQueue(PurgeQueueRequest.builder().queueUrl(queueUrl(client, role)).build());
    }
  }

  /** Returns approximate visible and in-flight message counts for {@code role}. */
  public static QueueCounts counts(SqsClient client, QueueRole role) {
    Map<QueueAttributeName, String> attrs =
        client
            .getQueueAttributes(
                GetQueueAttributesRequest.builder()
                    .queueUrl(queueUrl(client, role))
                    .attributeNames(
                        QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                        QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE)
                    .build())
            .attributes();
    int visible =
        Integer.parseInt(
            attrs.getOrDefault(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES, "0"));
    int notVisible =
        Integer.parseInt(
            attrs.getOrDefault(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE, "0"));
    return new QueueCounts(visible, notVisible);
  }

  /** Snapshot of visible and not-visible SQS message counts on one queue. */
  public record QueueCounts(int visible, int notVisible) {}
}
