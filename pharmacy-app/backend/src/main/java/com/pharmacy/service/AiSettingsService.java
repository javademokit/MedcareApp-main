package com.pharmacy.service;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.PharmacySettings;
import com.pharmacy.repo.Repos.PharmacySettingsRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** The ChatGPT (OpenAI) key and model, set by an admin on the Settings page. The key is stored encrypted and never returned. */
@Service
@RequiredArgsConstructor
public class AiSettingsService {
    private static final String ID = "ai-settings";
    static final List<String> MODELS = List.of("gpt-4o", "gpt-4o-mini", "gpt-4.1", "gpt-4.1-mini");

    public record AiSettings(boolean keySet, String model, List<String> models, String updatedBy, LocalDateTime updatedAt) {}
    public record AiUpdate(String apiKey, String model) {}

    private final PharmacySettingsRepository settings;
    private final AuditService audit;

    @Value("${app.settings-key:pharmacyone-settings-key-change-me}")
    private String secret;

    public AiSettings get() {
        PharmacySettings s = settings.findById(ID).orElse(null);
        if (s == null) return new AiSettings(false, "gpt-4o", MODELS, null, null);
        return new AiSettings(StringUtils.hasText(s.getOpenaiKeyEnc()), model(s), MODELS, s.getUpdatedBy(), s.getUpdatedAt());
    }

    public AiSettings update(AiUpdate r, String admin) {
        PharmacySettings old = settings.findById(ID).orElse(null);
        String enc = old == null ? null : old.getOpenaiKeyEnc();
        if (StringUtils.hasText(r.apiKey())) {
            String k = r.apiKey().trim();
            if (!k.startsWith("sk-") || k.length() < 20) throw ApiException.bad("That does not look like an OpenAI key. It starts with sk-.");
            enc = encrypt(k);
        }
        if (!StringUtils.hasText(enc)) throw ApiException.bad("Paste your OpenAI API key.");
        String model = r.model() != null && MODELS.contains(r.model()) ? r.model() : "gpt-4o";
        settings.save(PharmacySettings.builder().id(ID).openaiKeyEnc(enc).openaiModel(model).updatedBy(admin)
                .updatedAt(LocalDateTime.now(InventoryService.IST)).build());
        audit.log("AI_SETTINGS_UPDATED", "PharmacySettings", ID, "OpenAI key saved, model " + model);
        return get();
    }

    public String apiKey() {
        PharmacySettings s = settings.findById(ID).orElse(null);
        if (s == null || !StringUtils.hasText(s.getOpenaiKeyEnc())) return null;
        return decrypt(s.getOpenaiKeyEnc());
    }

    public String model() { PharmacySettings s = settings.findById(ID).orElse(null); return s == null ? "gpt-4o" : model(s); }

    private static String model(PharmacySettings s) { return s.getOpenaiModel() == null ? "gpt-4o" : s.getOpenaiModel(); }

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
        } catch (Exception e) { throw new IllegalStateException("Could not protect the key.", e); }
    }

    private String decrypt(String data) {
        try {
            byte[] all = Base64.getDecoder().decode(data);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
        } catch (Exception e) { throw new IllegalStateException("Could not read the saved key. Enter it again in Settings.", e); }
    }
}
