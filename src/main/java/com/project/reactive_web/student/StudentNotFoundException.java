package com.project.reactive_web.student;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class StudentNotFoundException extends ResponseStatusException {

    public StudentNotFoundException(Long id) {
        super(HttpStatus.NOT_FOUND, "No student with id " + id);
    }
}
