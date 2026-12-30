package com.zavetra.school.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** One signed-in browser. The id is a hash of the cookie, so a copy of the database cannot be used to sign in. */
@Document("portal_sessions")
public class PortalSession {
    @Id public String id;
    public String studentId;
    public Instant expiresAt;
}
