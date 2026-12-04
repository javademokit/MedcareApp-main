package com.pharmacy.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record BootstrapUsersProperties(List<SeedUser> defaultUsers) {
    public BootstrapUsersProperties {
        defaultUsers = defaultUsers == null ? List.of() : List.copyOf(defaultUsers);
    }

    public record SeedUser(String username, String fullName, String password, List<String> roles,
                           String pharmacistRegNo, boolean active) {}
}
