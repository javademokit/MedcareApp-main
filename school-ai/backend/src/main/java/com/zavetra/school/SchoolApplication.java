package com.zavetra.school;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;

// The repositories are nested inside Repos, and Spring skips nested ones unless told to look.
@SpringBootApplication
@EnableMongoRepositories(considerNestedRepositories = true)
public class SchoolApplication {
    public static void main(String[] args) {
        SpringApplication.run(SchoolApplication.class, args);
    }
}
