package com.project.reactive_web.student;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Table;

@Table("student")
public record Student(@Id Long id, String firstname, String lastname, int age) {

    static Student from(StudentRequest request) {
        return new Student(null, request.firstname(), request.lastname(), request.age());
    }
}
