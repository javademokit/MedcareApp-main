package com.example.payroll.service;

import com.example.payroll.dto.Dtos.EmployeeBankDetailsDto;
import com.example.payroll.dto.Dtos.EmployeeBankDetailsForm;
import com.example.payroll.model.Employee;
import com.example.payroll.repo.EmployeeRepository;
import com.example.payroll.repo.StructureRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmployeeBankDetailsServiceTest {
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final EmployeeService service = new EmployeeService(employees, mock(StructureRepository.class));
    private final Employee employee = new Employee();

    EmployeeBankDetailsServiceTest() {
        employee.setId(42L);
        employee.setCode("DT-000042");
        when(employees.findByCodeIgnoreCase("DT-000042")).thenReturn(Optional.of(employee));
        when(employees.save(any(Employee.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void savesOnlyTheLinkedEmployeeBankDetailsAndNormalizesIfsc() {
        EmployeeBankDetailsDto result = service.updateBankDetails("DT-000042",
                new EmployeeBankDetailsForm(" Example Bank ", " 123456789012 ", " hdfc0001234 "));

        assertEquals("Example Bank", result.bank());
        assertEquals("123456789012", result.bankAccountNumber());
        assertEquals("HDFC0001234", result.ifscCode());
        assertTrue(result.configured());
        assertEquals("HDFC0001234", employee.getIfscCode());
    }

    @Test
    void rejectsInvalidAccountNumbersAndIfscCodes() {
        ResponseStatusException invalidAccount = assertThrows(ResponseStatusException.class,
                () -> service.updateBankDetails("DT-000042",
                        new EmployeeBankDetailsForm("Example Bank", "12-34", "HDFC0001234")));
        ResponseStatusException invalidIfsc = assertThrows(ResponseStatusException.class,
                () -> service.updateBankDetails("DT-000042",
                        new EmployeeBankDetailsForm("Example Bank", "123456789012", "not-an-ifsc")));

        assertEquals(HttpStatus.BAD_REQUEST, invalidAccount.getStatusCode());
        assertEquals(HttpStatus.BAD_REQUEST, invalidIfsc.getStatusCode());
        verify(employees, never()).save(any(Employee.class));
    }
}
