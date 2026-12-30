package com.zavetra.school.model;

import java.time.Instant;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/** The school admin's sign-in. There is one record, with id "admin". Only a salted hash of the password is kept. */
@Document("admin_account")
public class AdminAccount {
    @Id public String id = "admin";
    public String username;
    public String salt;
    public String hash;
    public int failed;
    public Instant lockedUntil;
}
