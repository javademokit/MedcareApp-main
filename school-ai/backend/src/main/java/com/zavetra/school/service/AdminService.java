package com.zavetra.school.service;

import com.zavetra.school.model.AdminAccount;
import com.zavetra.school.model.AdminSession;
import com.zavetra.school.repo.Repos.AdminAccountRepository;
import com.zavetra.school.repo.Repos.AdminSessionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** School admin sign-in. The first person to open the admin page on this computer chooses the user name and password. */
@Service
public class AdminService {
    public static final Duration SESSION = Duration.ofHours(12);
    private static final String ID = "admin";
    private static final String WRONG = "The user name or password is not correct.";

    private final AdminAccountRepository accounts;
    private final AdminSessionRepository sessions;

    public AdminService(AdminAccountRepository accounts, AdminSessionRepository sessions, @Value("${app.admin-reset:false}") boolean reset) {
        this.accounts = accounts;
        this.sessions = sessions;
        if (reset) {
            accounts.deleteAll();
            sessions.deleteAll();
        }
    }

    public Map<String, Object> status(String token) {
        return Map.of("setUp", accounts.existsById(ID), "signedIn", signedIn(token));
    }

    public boolean signedIn(String token) {
        if (FinanceService.blank(token)) return false;
        AdminSession s = sessions.findById(Secrets.sha(token)).orElse(null);
        return s != null && Instant.now().isBefore(s.expiresAt);
    }

    private static void set(AdminAccount a, String password) {
        if (password == null || password.length() < 10 || password.length() > 200) throw new IllegalArgumentException("Use a password of at least 10 characters.");
        a.salt = Secrets.salt();
        a.hash = Secrets.hash(password, a.salt);
        a.failed = 0;
        a.lockedUntil = null;
    }

    public synchronized String setUp(String username, String password) {
        if (accounts.existsById(ID)) throw new IllegalArgumentException("The admin login is already set up. Sign in instead.");
        if (FinanceService.blank(username)) throw new IllegalArgumentException("Choose a user name.");
        AdminAccount a = new AdminAccount();
        a.username = username.trim();
        set(a, password);
        accounts.save(a);
        return start();
    }

    private String start() {
        Instant now = Instant.now();
        sessions.deleteByExpiresAtBefore(now);
        String token = Secrets.token();
        AdminSession s = new AdminSession();
        s.id = Secrets.sha(token);
        s.expiresAt = now.plus(SESSION);
        sessions.save(s);
        return token;
    }

    private void check(AdminAccount a, boolean nameOk, String password) {
        Instant now = Instant.now();
        if (a.lockedUntil != null && now.isBefore(a.lockedUntil)) throw new PortalService.Denied("Too many wrong tries. Try again after 15 minutes.");
        boolean ok = password != null && password.length() <= 200 && Secrets.matches(password, a.salt, a.hash);
        if (ok && nameOk) {
            a.failed = 0;
            a.lockedUntil = null;
            return;
        }
        a.failed++;
        if (a.failed >= PortalService.MAX_TRIES) { a.failed = 0; a.lockedUntil = now.plus(PortalService.LOCK_TIME); }
        accounts.save(a);
        throw new PortalService.Denied(WRONG);
    }

    public synchronized String login(String username, String password) {
        AdminAccount a = accounts.findById(ID).orElseThrow(() -> new IllegalArgumentException("Set up the admin login first."));
        check(a, username != null && username.trim().equalsIgnoreCase(a.username), password);
        accounts.save(a);
        return start();
    }

    /** Changes the password and signs out every other browser. */
    public synchronized String changePassword(String token, String current, String next) {
        if (!signedIn(token)) throw new PortalService.Denied("Sign in to continue.");
        AdminAccount a = accounts.findById(ID).orElseThrow(() -> new PortalService.Denied("Sign in to continue."));
        if (!Secrets.matches(current == null ? "" : current, a.salt, a.hash)) throw new IllegalArgumentException("The current password is not correct.");
        set(a, next);
        accounts.save(a);
        sessions.deleteAll();
        return start();
    }

    public void logout(String token) { if (!FinanceService.blank(token)) sessions.deleteById(Secrets.sha(token)); }
}
