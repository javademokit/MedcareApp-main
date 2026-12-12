package com.pharmacy.model;

import lombok.*;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;

@Data @Builder @NoArgsConstructor @AllArgsConstructor
@Document("supplier_item_map")
@CompoundIndexes({
        @CompoundIndex(name = "supplier_item_normalized_name",
                def = "{'supplierId':1,'normalizedSupplierItemName':1}", unique = true),
        @CompoundIndex(name = "supplier_item_codes", def = "{'supplierId':1,'rackCode':1,'mfrCode':1}")
})
public class SupplierItemMap {
    @Id private String id;
    private String supplierId;
    private String supplierItemName;
    private String normalizedSupplierItemName;
    private String rackCode;
    private String mfrCode;
    private String medicineId;
}
