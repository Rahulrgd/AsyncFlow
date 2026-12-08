package com.project.reactive_web.student;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

/** The whole app (Netty, WebFlux, R2DBC, Flyway) against a real MySQL. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.stream-delay=200ms")
@Testcontainers
class StudentApiTest {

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

    @Autowired
    WebTestClient client;

    @Autowired
    StudentRepository repository;

    @BeforeEach
    void seed() {
        repository.deleteAll()
                .thenMany(repository.saveAll(List.of(
                        new Student(null, "Asha", "Verma", 21),
                        new Student(null, "Ravi", "Kumar", 22),
                        new Student(null, "Ashok", "Singh", 23))))
                .blockLast(); // test setup only
    }

    @Test
    void createThenRead() {
        Student created = client.post().uri("/api/v1/students")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new StudentRequest("Meena", "Joshi", 20))
                .exchange()
                .expectStatus().isCreated()
                .expectBody(Student.class).returnResult().getResponseBody();

        assertThat(created.id()).isNotNull();
        client.get().uri("/api/v1/students/{id}", created.id()).exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.firstname").isEqualTo("Meena");
    }

    @Test
    void missingStudentIs404NotAnEmpty200() {
        client.get().uri("/api/v1/students/{id}", 999_999).exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void deleteRespondsOnlyAfterTheRowIsGone() {
        Long id = repository.findAll().blockFirst().id();

        client.delete().uri("/api/v1/students/{id}", id).exchange()
                .expectStatus().isNoContent();

        // Checked straight after the response, with no waiting: the row is already gone.
        assertThat(repository.existsById(id).block()).isFalse();
    }

    @Test
    void deletingAMissingStudentIs404() {
        client.delete().uri("/api/v1/students/{id}", 999_999).exchange()
                .expectStatus().isNotFound();
    }

    @Test
    void invalidStudentIs400() {
        client.post().uri("/api/v1/students")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"firstname\":\"\",\"lastname\":\"X\",\"age\":0}")
                .exchange()
                .expectStatus().isBadRequest();
    }

    @Test
    void searchIsCaseInsensitive() {
        client.get().uri("/api/v1/students/search?name=ash").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.length()").isEqualTo(2);
    }

    @Test
    void streamSendsEachStudentAsSoonAsItIsReady() {
        Flux<Student> events = client.get().uri("/api/v1/students/stream")
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus().isOk()
                .returnResult(Student.class).getResponseBody();

        List<Long> arrivals = new ArrayList<>();
        long start = System.nanoTime();
        StepVerifier.create(events.doOnNext(s -> arrivals.add((System.nanoTime() - start) / 1_000_000)))
                .expectNextCount(3)
                .verifyComplete();

        // 200 ms between items: the first one arrives well before the last one.
        assertThat(arrivals).hasSize(3);
        assertThat(arrivals.get(2) - arrivals.get(0)).isGreaterThanOrEqualTo(300);
    }
}
