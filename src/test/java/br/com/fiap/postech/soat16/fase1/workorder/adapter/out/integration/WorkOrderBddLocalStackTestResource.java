package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

import java.net.URI;
import java.nio.file.Path;
import java.util.Map;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

public class WorkOrderBddLocalStackTestResource implements QuarkusTestResourceLifecycleManager {
    private GenericContainer<?> localStack;

    @Override
    public Map<String, String> start() {
        localStack = new GenericContainer<>(DockerImageName.parse("localstack/localstack:3.8"))
                .withEnv("SERVICES", "sns,sqs")
                .withEnv("SQS_ENDPOINT_STRATEGY", "path")
                .withCopyFileToContainer(MountableFile.forHostPath(Path.of("infra/localstack/setup-events.sh")),
                        "/etc/localstack/init/ready.d/setup-events.sh")
                .withExposedPorts(4566)
                .waitingFor(Wait.forLogMessage(".*Ready\\..*\\n", 1));
        localStack.start();
        String endpoint = "http://%s:%d".formatted(localStack.getHost(), localStack.getMappedPort(4566));
        var credentials = StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test"));
        String queueUrl;
        try (var sqs = SqsClient.builder().endpointOverride(URI.create(endpoint)).region(Region.US_EAST_1)
                .credentialsProvider(credentials).build()) {
            queueUrl = sqs.getQueueUrl(builder -> builder.queueName("os-events.fifo")).queueUrl();
        }
        System.setProperty("aws.accessKeyId", "test");
        System.setProperty("aws.secretAccessKey", "test");
        return Map.of("bdd.events.endpoint", endpoint, "app.events.sqs.queue-url", queueUrl,
                "app.events.sqs.endpoint", endpoint, "app.events.aws.region", "us-east-1");
    }

    @Override
    public void stop() {
        System.clearProperty("aws.accessKeyId");
        System.clearProperty("aws.secretAccessKey");
        if (localStack != null) {
            localStack.stop();
        }
    }
}
