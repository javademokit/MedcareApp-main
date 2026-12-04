package com.pharmacy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.pharmacy.model.User;
import com.pharmacy.repo.Repos.BatchRepository;
import com.pharmacy.repo.Repos.MedicineRepository;
import com.pharmacy.repo.Repos.SupplierRepository;
import com.pharmacy.repo.Repos.UserRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class DataSeederTest {
    @Mock private UserRepository users;
    @Mock private MedicineRepository medicines;
    @Mock private BatchRepository batches;
    @Mock private SupplierRepository suppliers;
    @Mock private PasswordEncoder passwordEncoder;

    @Test
    void seedsConfiguredUsersAndHashesTheirPasswords() {
        when(users.count()).thenReturn(0L);
        when(medicines.count()).thenReturn(1L);
        when(users.existsByUsernameIgnoreCase(anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenAnswer(call -> "hashed-" + call.getArgument(0));
        when(users.save(any(User.class))).thenAnswer(call -> call.getArgument(0));
        BootstrapUsersProperties properties = new BootstrapUsersProperties(List.of(
                new BootstrapUsersProperties.SeedUser("omc", "OMC Admin", "examplepass", List.of("ADMIN"), null, true),
                new BootstrapUsersProperties.SeedUser("pharmacist", "Demo Pharmacist", "examplepass",
                        List.of("PHARMACIST"), "KA-12345", true)));
        DataSeeder seeder = new DataSeeder(users, medicines, batches, suppliers, passwordEncoder, properties);

        seeder.run();

        ArgumentCaptor<User> captured = ArgumentCaptor.forClass(User.class);
        verify(users, times(2)).save(captured.capture());
        List<User> seeded = captured.getAllValues();
        assertEquals("omc", seeded.get(0).getUsername());
        assertEquals(Set.of("ADMIN"), seeded.get(0).getRoles());
        assertEquals("hashed-examplepass", seeded.get(0).getPasswordHash());
        assertEquals("pharmacist", seeded.get(1).getUsername());
        assertEquals("KA-12345", seeded.get(1).getPharmacistRegNo());
        assertEquals(Set.of("PHARMACIST"), seeded.get(1).getRoles());
    }
}
