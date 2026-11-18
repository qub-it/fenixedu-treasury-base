package org.fenixedu.treasury.dto.document;

import java.math.BigDecimal;

import org.fenixedu.treasury.domain.Vat;

// #qubIT-Fenix-9934
public record InvoiceEntryCalculationBean(BigDecimal unitAmount, BigDecimal quantity, Vat vat, BigDecimal netAmount,
                                          BigDecimal vatAmount, BigDecimal amountWithVat) {
}
