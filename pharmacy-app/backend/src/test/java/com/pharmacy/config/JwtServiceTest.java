package com.pharmacy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.JwtSigningKey;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Encoders;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;

class JwtServiceTest {
    @Test
    void persistsGeneratedKeyAndReusesItAfterRestart() {
        MongoTemplate mongo = org.mockito.Mockito.mock(MongoTemplate.class);
        AtomicReference<JwtSigningKey> stored = new AtomicReference<>();
        when(mongo.findById("jwt-signing-key", JwtSigningKey.class))
                .thenAnswer(invocation -> stored.get());
        when(mongo.insert(any(JwtSigningKey.class))).thenAnswer(invocation -> {
            JwtSigningKey record = invocation.getArgument(0);
            stored.set(record);
            return record;
        });

        JwtService firstInstance = new JwtService(mongo, 480);
        String token = firstInstance.create("admin", List.of("ADMIN"), null);
        JwtService restartedInstance = new JwtService(mongo, 480);

        assertEquals("admin", restartedInstance.parse(token).getSubject());
        verify(mongo, times(1)).insert(any(JwtSigningKey.class));
    }

    @Test
    void reusesKeyCreatedByAnotherInstanceDuringConcurrentStartup() {
        MongoTemplate mongo = org.mockito.Mockito.mock(MongoTemplate.class);
        JwtSigningKey persisted = new JwtSigningKey("jwt-signing-key",
                Encoders.BASE64.encode(Jwts.SIG.HS256.key().build().getEncoded()));
        when(mongo.findById("jwt-signing-key", JwtSigningKey.class))
                .thenReturn(null, persisted);
        when(mongo.insert(any(JwtSigningKey.class)))
                .thenThrow(new DuplicateKeyException("key already inserted"));

        JwtService service = new JwtService(mongo, 480);
        String token = service.create("admin", List.of("ADMIN"), null);

        assertEquals("admin", service.parse(token).getSubject());
    }
}
