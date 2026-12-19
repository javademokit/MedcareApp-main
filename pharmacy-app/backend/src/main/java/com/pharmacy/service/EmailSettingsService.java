package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.PharmacySettings;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.Properties;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** Outgoing email (for example Gmail) configured from the Settings page. The password is stored encrypted and never returned. */
@Service
@RequiredArgsConstructor
public class EmailSettingsService {
    private static final Logger log = LoggerFactory.getLogger(EmailSettingsService.class);
    private static final String ID = "email-settings";

    public record EmailSettings(String host, int port, String username, String fromName, boolean starttls,
                                boolean passwordSet, boolean configured, String updatedBy, LocalDateTime updatedAt) {}
    public record EmailUpdate(String host, Integer port, String username, String password, String fromName, Boolean starttls) {}

    private final PharmacySettingsRepository settings;
    private final AuditService audit;

    @Value("${app.settings-key:pharmacyone-settings-key-change-me}")
    private String secret;

    public EmailSettings get() {
        PharmacySettings s = settings.findById(ID).orElse(null);
        if (s == null) return new EmailSettings("smtp.gmail.com", 587, "", "", true, false, false, null, null);
        boolean pw = StringUtils.hasText(s.getSmtpPasswordEnc());
        return new EmailSettings(nz(s.getSmtpHost()), s.getSmtpPort() == null ? 587 : s.getSmtpPort(), nz(s.getSmtpUsername()),
                nz(s.getSmtpFromName()), s.getSmtpStarttls() == null || s.getSmtpStarttls(), pw,
                StringUtils.hasText(s.getSmtpHost()) && StringUtils.hasText(s.getSmtpUsername()) && pw, s.getUpdatedBy(), s.getUpdatedAt());
    }

    public EmailSettings update(EmailUpdate r, String admin) {
        if (r.host() == null || r.host().isBlank()) throw ApiException.bad("Enter the SMTP server, for example smtp.gmail.com.");
        if (r.username() == null || !r.username().contains("@")) throw ApiException.bad("Enter the email address you send from.");
        int port = r.port() == null ? 587 : r.port();
        if (port < 1 || port > 65535) throw ApiException.bad("Port must be between 1 and 65535.");
        PharmacySettings old = settings.findById(ID).orElse(null);
        String enc = old == null ? null : old.getSmtpPasswordEnc();
        if (StringUtils.hasText(r.password())) enc = encrypt(r.password().replaceAll("\\s+", ""));
        if (!StringUtils.hasText(enc)) throw ApiException.bad("Enter the app password.");
        settings.save(PharmacySettings.builder().id(ID).smtpHost(r.host().trim()).smtpPort(port).smtpUsername(r.username().trim())
                .smtpPasswordEnc(enc).smtpFromName(r.fromName() == null ? null : r.fromName().trim())
                .smtpStarttls(r.starttls() == null || r.starttls()).updatedBy(admin)
                .updatedAt(LocalDateTime.now(InventoryService.IST)).build());
        audit.log("EMAIL_SETTINGS_UPDATED", "PharmacySettings", ID, "Outgoing email set to " + r.username().trim());
        return get();
    }

    /** A ready mail sender, or null when nothing is configured here. */
    public JavaMailSenderImpl sender() {
        PharmacySettings s = settings.findById(ID).orElse(null);
        if (s == null || !StringUtils.hasText(s.getSmtpHost()) || !StringUtils.hasText(s.getSmtpUsername())
                || !StringUtils.hasText(s.getSmtpPasswordEnc())) return null;
        JavaMailSenderImpl m = new JavaMailSenderImpl();
        m.setHost(s.getSmtpHost());
        m.setPort(s.getSmtpPort() == null ? 587 : s.getSmtpPort());
        m.setUsername(s.getSmtpUsername());
        m.setPassword(decrypt(s.getSmtpPasswordEnc()));
        m.setDefaultEncoding("UTF-8");
        Properties p = m.getJavaMailProperties();
        p.put("mail.smtp.auth", "true");
        boolean tls = s.getSmtpStarttls() == null || s.getSmtpStarttls();
        p.put("mail.smtp.starttls.enable", String.valueOf(tls));
        if (!tls && m.getPort() == 465) p.put("mail.smtp.ssl.enable", "true");
        p.put("mail.smtp.connectiontimeout", "10000");
        p.put("mail.smtp.timeout", "15000");
        p.put("mail.smtp.writetimeout", "15000");
        return m;
    }

    public String fromAddress() { PharmacySettings s = settings.findById(ID).orElse(null); return s == null ? null : s.getSmtpUsername(); }
    public String fromName() { PharmacySettings s = settings.findById(ID).orElse(null); return s == null ? null : s.getSmtpFromName(); }

    public void sendTest(String to) {
        JavaMailSenderImpl m = sender();
        if (m == null) throw ApiException.bad("Save the email settings first.");
        if (to == null || !to.contains("@")) throw ApiException.bad("Enter an email address to send the test to.");
        try {
            MimeMessage msg = m.createMimeMessage();
            MimeMessageHelper h = new MimeMessageHelper(msg, false, "UTF-8");
            h.setFrom(m.getUsername(), StringUtils.hasText(fromName()) ? fromName() : m.getUsername());
            h.setTo(to.trim());
            h.setSubject("Test email from your pharmacy software");
            h.setText("This is a test email. Your email settings are working.", false);
            m.send(msg);
        } catch (Exception e) {
            log.warn("Test email failed: {}", e.toString());
            String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (why.contains("535") || why.toLowerCase().contains("authentication"))
                throw ApiException.bad("Gmail refused the sign-in. Use a 16-character App Password (not your normal password) and check the email address.");
            throw ApiException.bad("Could not send the test email: " + why);
        }
    }

    private SecretKeySpec key() throws Exception {
        return new SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(secret.getBytes(StandardCharsets.UTF_8)), "AES");
    }

    private String encrypt(String plain) {
        try {
            byte[] iv = new byte[12]; new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            byte[] enc = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] all = new byte[iv.length + enc.length];
            System.arraycopy(iv, 0, all, 0, iv.length); System.arraycopy(enc, 0, all, iv.length, enc.length);
            return Base64.getEncoder().encodeToString(all);
        } catch (Exception e) { throw new IllegalStateException("Could not protect the password.", e); }
    }

    private String decrypt(String data) {
        try {
            byte[] all = Base64.getDecoder().decode(data);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) { throw new IllegalStateException("Could not read the saved password. Enter it again in Settings.", e); }
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
