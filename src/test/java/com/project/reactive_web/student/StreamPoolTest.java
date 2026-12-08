package com.project.reactive_web.student;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.reactive.function.client.WebClient;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import io.r2dbc.pool.ConnectionPool;
import io.r2dbc.spi.ConnectionFactory;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

/**
 * A slow stream must not keep a database connection while it is waiting between items.
 * Six clients stream at the same time. Once each has its first item, the query is done,
 * so no connection should still be checked out of the pool.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.stream-delay=300ms")
@Testcontainers
class StreamPoolTest {

    @Container
    static MySQLContainer<?> mysql = new MySQLContainer<>("mysql:8.4");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        String hostAndDb = mysql.getHost() + ":" + mysql.getMappedPort(3306) + "/" + mysql.getDatabaseName();
        registry.add("spring.r2dbc.url", () -> "r2dbc:mysql://" + hostAndDb);
        registry.add("spring.flyway.url", () -> "jdbc:mysql://" + hostAndDb);
        registry.add("DB_USERNAME", mysql::getUsername);
        registry.add("DB_PASSWORD", mysql::getPassword);
    }

    @LocalServerPort
    int port;

    @Autowired
    StudentRepository repository;

    @Autowired
    ConnectionFactory connectionFactory;

    @Test
    void streamsDoNotHoldConnectionsWhileWaiting() throws InterruptedException {
        repository.deleteAll().thenMany(repository.saveAll(List.of(
                new Student(null, "Asha", "Verma", 21),
                new Student(null, "Ravi", "Kumar", 22),
                new Student(null, "Meena", "Joshi", 20),
                new Student(null, "Arjun", "Rao", 23)))).blockLast();

        WebClient http = WebClient.create("http://localhost:" + port);
        CountDownLatch everyClientHasFirstItem = new CountDownLatch(6);
        AtomicLong received = new AtomicLong();

        Disposable streams = Flux.range(1, 6)
                .flatMap(i -> http.get().uri("/api/v1/students/stream")
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .retrieve()
                        .bodyToFlux(Student.class)
                        .index()
                        .doOnNext(item -> {
                            received.incrementAndGet();
                            if (item.getT1() == 0) {
                                everyClientHasFirstItem.countDown();
                            }
                        }))
                .subscribe();
        try {
            assertThat(everyClientHasFirstItem.await(10, TimeUnit.SECONDS)).isTrue();
            // Each stream still has 3 items to send, about 0.9 s of waiting.
            int checkedOut = ((ConnectionPool) connectionFactory).getMetrics().orElseThrow().acquiredSize();
            assertThat(checkedOut).as("connections checked out mid-stream").isZero();
            assertThat(received.get()).isLessThan(24);
        } finally {
            streams.dispose();
        }
    }
}
