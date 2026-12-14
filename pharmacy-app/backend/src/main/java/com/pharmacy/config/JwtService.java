package com.pharmacy.config;

import com.pharmacy.model.JwtSigningKey;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.io.Encoders;
import io.jsonwebtoken.security.Keys;
import java.util.Date;
import java.util.List;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

@Component
public class JwtService {
    private static final String SIGNING_KEY_ID = "jwt-signing-key";

    private final SecretKey key;
    private final long expiryMs;

    public JwtService(MongoTemplate mongo,
                      @Value("${app.jwt.expiry-minutes}") long minutes) {
        this.key = loadOrCreateKey(mongo);
        this.expiryMs = minutes * 60_000;
    }

    private static SecretKey loadOrCreateKey(MongoTemplate mongo) {
        JwtSigningKey stored = mongo.findById(SIGNING_KEY_ID, JwtSigningKey.class);
        if (stored == null) {
            SecretKey generated = Jwts.SIG.HS256.key().build();
            JwtSigningKey record = new JwtSigningKey(
                    SIGNING_KEY_ID, Encoders.BASE64.encode(generated.getEncoded()));
            try {
                stored = mongo.insert(record);
            } catch (DuplicateKeyException duplicate) {
                stored = mongo.findById(SIGNING_KEY_ID, JwtSigningKey.class);
                if (stored == null) {
                    throw duplicate;
                }
            }
        }
        if (stored.getKeyBase64() == null || stored.getKeyBase64().isBlank()) {
            throw new IllegalStateException("JWT signing key record is empty in MongoDB.");
        }
        return Keys.hmacShaKeyFor(Decoders.BASE64.decode(stored.getKeyBase64()));
    }

    public String create(String username, List<String> roles, String branchId) {
        Date now = new Date();
        return Jwts.builder().subject(username).claim("roles", roles)
                .claim("branchId", branchId)
                .issuedAt(now).expiration(new Date(now.getTime() + expiryMs))
                .signWith(key).compact();
    }

    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }
}
