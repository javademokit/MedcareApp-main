package com.pharmacy;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.mongodb.repository.config.EnableMongoRepositories;
import com.pharmacy.config.BootstrapUsersProperties;

@SpringBootApplication
@EnableMongoRepositories(considerNestedRepositories = true)
@EnableConfigurationProperties(BootstrapUsersProperties.class)
public class PharmacyApplication {
    public static void main(String[] args) {
        SpringApplication.run(PharmacyApplication.class, args);
    }
}
