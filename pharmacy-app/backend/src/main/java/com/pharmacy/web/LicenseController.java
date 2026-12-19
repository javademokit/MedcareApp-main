package com.pharmacy.web;

import com.pharmacy.service.LicenseService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/license")
@RequiredArgsConstructor
public class LicenseController {
    private final LicenseService license;

    @GetMapping("/status")
    public LicenseService.Status status() { return license.status(); }
}
