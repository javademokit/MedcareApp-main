package com.example.payroll.service;

import com.example.payroll.dto.Dtos.PayrollRow;
import com.example.payroll.model.CalcType;
import com.example.payroll.model.ComponentKind;
import com.example.payroll.model.Employee;
import com.example.payroll.model.Structure;
import com.example.payroll.model.StructureComponent;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PayrollCalculatorOvertimeTest {
    @Test
    void includesApprovedOvertimeInGrossBeforeCalculatingGrossBasedDeductions() {
        Employee employee = new Employee();
        employee.setId(42L);
        employee.setCode("DT-000042");
        employee.setName("Dr. Example");
        employee.setMonthlyGross(new BigDecimal("1000"));
        Structure structure = new Structure();
        structure.setName("Standard");
        structure.setBasicPct(new BigDecimal("100"));
        StructureComponent grossTax = new StructureComponent();
        grossTax.setName("Gross tax");
        grossTax.setKind(ComponentKind.DEDUCTION);
        grossTax.setCalcType(CalcType.PCT_GROSS);
        grossTax.setCalcValue(new BigDecimal("10"));
        structure.setComponents(List.of(grossTax));
        employee.setStructure(structure);

        PayrollRow row = new PayrollCalculator().calculate(employee, YearMonth.of(2026, 10), Map.of(),
                new BigDecimal("200"));

        assertEquals(new BigDecimal("1200.00"), row.gross());
        assertEquals(new BigDecimal("120.00"), row.totalDeductions());
        assertEquals(new BigDecimal("1080.00"), row.net());
        assertEquals("Approved overtime", row.earnings().get(1).name());
        assertEquals(new BigDecimal("200.00"), row.earnings().get(1).amount());
    }
}
