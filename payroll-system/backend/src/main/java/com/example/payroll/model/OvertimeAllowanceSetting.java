package com.example.payroll.model;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Document(collection = "overtimeAllowanceSettings")
public class OvertimeAllowanceSetting {
    @Id
    private String id;
    @Indexed(unique = true)
    private String employeeRole;
    private BigDecimal dailyAllowance;
    private LocalDateTime updatedAt;
    private String updatedBy;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getEmployeeRole() { return employeeRole; }
    public void setEmployeeRole(String employeeRole) { this.employeeRole = employeeRole; }
    public BigDecimal getDailyAllowance() { return dailyAllowance; }
    public void setDailyAllowance(BigDecimal dailyAllowance) { this.dailyAllowance = dailyAllowance; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
}
