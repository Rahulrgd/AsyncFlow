package com.project.reactive_web.student;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Every method returns a Mono or Flux and never subscribes itself:
 * WebFlux subscribes when it writes the response, so nothing runs
 * unless the caller asked for it, and errors reach the caller.
 */
@Service
public class StudentService {

    private final StudentRepository repository;
    private final Duration streamDelay;

    public StudentService(StudentRepository repository, @Value("${app.stream-delay}") Duration streamDelay) {
        this.repository = repository;
        this.streamDelay = streamDelay;
    }

    public Flux<Student> findAll() {
        return repository.findAll();
    }

    /**
     * Same rows, one by one, with a pause between them.
     * The rows are read first, so the database connection goes back to the pool
     * straight away. Delaying the query's Flux itself would keep a connection
     * checked out for the whole (slow) stream, and a few slow clients would use
     * up the pool.
     */
    public Flux<Student> stream() {
        return repository.findAll()
                .collectList()
                .flatMapMany(Flux::fromIterable)
                .delayElements(streamDelay);
    }

    public Mono<Student> findById(Long id) {
        return repository.findById(id)
                .switchIfEmpty(Mono.error(() -> new StudentNotFoundException(id)));
    }

    public Mono<Student> create(StudentRequest request) {
        return repository.save(Student.from(request));
    }

    public Flux<Student> searchByFirstname(String name) {
        return repository.findAllByFirstnameContainingIgnoreCase(name);
    }

    public Mono<Void> deleteById(Long id) {
        return findById(id).flatMap(repository::delete);
    }
}
