package com.pharmacy.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;

@Configuration
public class MongoConfig {
    /** Enables @Transactional across Mongo writes (needs a replica set; off by default for a standalone MongoDB, set PHARMACY_MONGO_TRANSACTIONS=true with ?replicaSet=rs0). */
    @Bean
    @ConditionalOnProperty(name = "pharmacy.mongo.transactions", havingValue = "true")
    MongoTransactionManager transactionManager(MongoDatabaseFactory dbFactory) {
        return new MongoTransactionManager(dbFactory);
    }
}
