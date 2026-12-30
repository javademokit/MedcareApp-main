package com.zavetra.school.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One browser signed in as school admin. The id is a hash of the cookie. Kept apart from student sessions. */
@Document("admin_sessions")
public class AdminSession {
    @Id public String id;
    public Instant expiresAt;
}
