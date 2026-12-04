package com.pharmacy.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DosingRule {
    private String id;
    private String medicineId;
    private PatientGroup group;
    private Integer minAgeMonths;
    private Integer maxAgeMonths;
    private Double minWeightKg;
    private Double maxWeightKg;
    private DoseType doseType;
    private Double doseMgPerKg;
    private Double fixedDoseMg;
    private Double maxDailyDoseMg;
    private Integer timesPerDay;
}
