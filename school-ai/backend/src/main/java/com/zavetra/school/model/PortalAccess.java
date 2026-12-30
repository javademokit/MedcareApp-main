package com.zavetra.school.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** A student's sign-in. The id is the student id. Only a salted hash of the PIN is kept, never the PIN. */
@Document("portal_access")
public class PortalAccess {
    @Id public String id;
    public String salt;
    public String hash;
    public String createdAt;
    public String lastLogin;
    public int failed;
    public Instant lockedUntil;
}
