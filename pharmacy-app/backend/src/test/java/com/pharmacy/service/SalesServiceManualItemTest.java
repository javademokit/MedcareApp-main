package com.pharmacy.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.pharmacy.common.ApiException;
import com.pharmacy.model.Sale;
import com.pharmacy.web.Dto.ManualSaleItemReq;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Manual (non-registered) bill items: pricing and validation. */
class SalesServiceManualItemTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);

    private static ManualSaleItemReq item(String price, int qty, String discount, String gst, boolean inclusive) {
        return new ManualSaleItemReq("Dolo 650", "MEDICINE", qty, "Strip", new BigDecimal(price),
                discount == null ? null : new BigDecimal(discount), new BigDecimal(gst), inclusive,
                " B123 ", TODAY.plusMonths(6), "3004", "  ");
    }

    @Test
    void priceExcludingGstAddsGstOnTop() {
        Sale.Line l = SalesService.buildManualLine(item("45.50", 3, "10", "12", false), false);

        assertEquals(new BigDecimal("13.65"), l.getDiscountAmount());   // 136.50 x 10%
        assertEquals(new BigDecimal("122.85"), l.getTaxable());
        assertEquals(new BigDecimal("7.37"), l.getCgst());              // 14.74 split
        assertEquals(new BigDecimal("7.37"), l.getSgst());
        assertEquals(new BigDecimal("0.00"), l.getIgst());
        assertEquals(new BigDecimal("137.59"), l.getTotal());
    }

    @Test
    void priceIncludingGstTakesGstOutLikeMrp() {
        Sale.Line l = SalesService.buildManualLine(item("45.50", 3, "10", "12", true), true);

        assertEquals(new BigDecimal("122.85"), l.getTotal());
        assertEquals(new BigDecimal("109.69"), l.getTaxable());
        assertEquals(new BigDecimal("13.16"), l.getIgst());
        assertEquals(new BigDecimal("0.00"), l.getCgst());
        assertTrue(l.getPriceIncludesGst());
    }

    @Test
    void manualLineHasNoCatalogueIdsAndKeepsTypedDetails() {
        Sale.Line l = SalesService.buildManualLine(item("20", 2, null, "0", false), false);

        assertEquals(Sale.SOURCE_MANUAL, l.getItemSource());
        assertTrue(l.isManual());
        assertNull(l.getMedicineId());
        assertNull(l.getBatchId());
        assertNull(l.getSupplierId());
        assertEquals("Dolo 650", l.getName());
        assertEquals("MEDICINE", l.getItemType());
        assertEquals("Strip", l.getUnit());
        assertEquals("B123", l.getBatchNo());
        assertEquals("3004", l.getHsn());
        assertNull(l.getRemarks());                                     // blank remarks are not stored
        assertEquals(BigDecimal.ZERO, l.getDiscountPercent());
        assertEquals(new BigDecimal("40.00"), l.getTotal());
    }

    @Test
    void billWithAManualLineReportsIt() {
        Sale.Line manual = SalesService.buildManualLine(item("20", 1, "0", "5", true), false);
        Sale.Line catalog = Sale.Line.builder().itemSource(Sale.SOURCE_CATALOG).batchId("b1").build();
        Sale.Line legacy = Sale.Line.builder().batchId("b2").build();   // saved before itemSource existed

        assertTrue(Sale.builder().items(List.of(catalog, manual)).build().hasManualItems());
        assertFalse(Sale.builder().items(List.of(catalog, legacy)).build().hasManualItems());
        assertFalse(legacy.isManual());
    }

    @Test
    void acceptsAValidItem() {
        assertDoesNotThrow(() -> SalesService.validateManualItem(item("45.50", 3, "10", "12", false), 30, TODAY));
    }

    @Test
    void rejectsUnknownGstRate() {
        ApiException e = assertThrows(ApiException.class,
                () -> SalesService.validateManualItem(item("10", 1, "0", "7", false), 30, TODAY));
        assertTrue(e.getMessage().contains("GST"));
    }

    @Test
    void rejectsDiscountAboveTheRoleLimit() {
        ApiException e = assertThrows(ApiException.class,
                () -> SalesService.validateManualItem(item("10", 1, "35", "5", false), 30, TODAY));
        assertTrue(e.getMessage().contains("30%"));
    }

    @Test
    void rejectsExpiredItem() {
        ManualSaleItemReq expired = new ManualSaleItemReq("Cough syrup", "MEDICINE", 1, "Bottle", new BigDecimal("90"),
                BigDecimal.ZERO, new BigDecimal("5"), true, null, TODAY.minusDays(1), null, null);
        assertThrows(ApiException.class, () -> SalesService.validateManualItem(expired, 30, TODAY));
    }

    @Test
    void rejectsZeroPriceAndBlankName() {
        assertThrows(ApiException.class,
                () -> SalesService.validateManualItem(item("0", 1, "0", "5", false), 30, TODAY));
        ManualSaleItemReq noName = new ManualSaleItemReq("  ", "GENERAL_PRODUCT", 1, "Piece", BigDecimal.TEN,
                BigDecimal.ZERO, BigDecimal.ZERO, false, null, null, null, null);
        assertThrows(ApiException.class, () -> SalesService.validateManualItem(noName, 30, TODAY));
    }
}
