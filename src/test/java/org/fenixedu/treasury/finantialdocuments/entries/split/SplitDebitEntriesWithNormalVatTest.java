package org.fenixedu.treasury.finantialdocuments.entries.split;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import org.fenixedu.treasury.base.BasicTreasuryUtils;
import org.fenixedu.treasury.base.FenixFrameworkRunner;
import org.fenixedu.treasury.domain.AdhocCustomer;
import org.fenixedu.treasury.domain.Customer;
import org.fenixedu.treasury.domain.CustomerType;
import org.fenixedu.treasury.domain.FinantialEntity;
import org.fenixedu.treasury.domain.FinantialInstitution;
import org.fenixedu.treasury.domain.Product;
import org.fenixedu.treasury.domain.Vat;
import org.fenixedu.treasury.domain.VatType;
import org.fenixedu.treasury.domain.debt.DebtAccount;
import org.fenixedu.treasury.domain.document.DebitEntry;
import org.fenixedu.treasury.domain.document.DebitNote;
import org.fenixedu.treasury.domain.document.DocumentNumberSeries;
import org.fenixedu.treasury.domain.document.FinantialDocumentType;
import org.fenixedu.treasury.domain.document.InvoiceEntry;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import pt.ist.fenixframework.FenixFramework;

@RunWith(FenixFrameworkRunner.class)
public class SplitDebitEntriesWithNormalVatTest {

    private static final DateTime ENTRY_DATE = new LocalDate(2021, 9, 1).toDateTimeAtStartOfDay();
    private static final LocalDate DUE_DATE = new LocalDate(2021, 9, 30);
    private static final String UNIT_AMOUNT = "4.065";

    @BeforeClass
    public static void startUp() {
        BasicTreasuryUtils.startup(() -> {
            FinantialInstitution institution = getFinatialInstitution();
            AdhocCustomer customer =
                    AdhocCustomer.create(CustomerType.findByCode("ADHOC").findFirst().get(), Customer.DEFAULT_FISCAL_NUMBER,
                            "Cliente", "morada", "", "", "", "pt", "", List.of(institution));
            DebtAccount.create(institution, customer);
            return null;
        });
    }

    @Test
    public void tc01_splitAlmostAllAmount() {
        assertSplitAmounts("4.99", "4.0569", "4.0569", "0.93", "0.0081", "0.0081", "0.00", "0.01");
    }

    @Test
    public void tc02_splitAlmostThreeQuartersOfAmount() {
        assertSplitAmounts("4.01", "3.2602", "3.2602", "0.75", "0.8049", "0.8049", "0.19", "0.99");
    }

    @Test
    public void tc03_splitHalfOfAmount() {
        assertSplitAmounts("2.50", "2.0325", "2.0325", "0.47", "2.0325", "2.0325", "0.47", "2.50");
    }

    @Test
    public void tc04_splitIntermediateAmount() {
        assertSplitAmounts("1.99", "1.6179", "1.6179", "0.37", "2.4472", "2.4472", "0.56", "3.01");
    }

    @Test
    public void tc05_splitSmallestAmount() {
        assertSplitAmounts("0.01", "0.0081", "0.0081", "0.00", "4.0569", "4.0569", "0.93", "4.99");
    }

    private static void assertSplitAmounts(String splitAmountWithVat, String splitUnitAmount, String splitNetAmount,
            String splitVatAmount, String remainingUnitAmount, String remainingNetAmount, String remainingVatAmount,
            String remainingAmountWithVat) {
        DebitEntry debitEntry = debitEntry(UNIT_AMOUNT, "1", vat("NOR"));
        assertAmounts(debitEntry, UNIT_AMOUNT, UNIT_AMOUNT, "0.93", "5.00");

        DebitEntry splittedDebitEntry = debitEntry.splitDebitEntry(new BigDecimal(splitAmountWithVat), "teste");

        assertEquals(1, debitEntry.getSplittedDebitEntriesSet().size());
        assertTrue(debitEntry.getSplittedDebitEntriesSet().contains(splittedDebitEntry));
        assertAmounts(splittedDebitEntry, splitUnitAmount, splitNetAmount, splitVatAmount, splitAmountWithVat);
        assertAmounts(debitEntry, remainingUnitAmount, remainingNetAmount, remainingVatAmount, remainingAmountWithVat);
    }

    private static void assertAmounts(InvoiceEntry entry, String unitAmount, String netAmount, String vatAmount,
            String amountWithVat) {
        assertEquals(0, entry.getAmount().compareTo(new BigDecimal(unitAmount)));
        assertEquals(0, entry.getNetAmount().compareTo(new BigDecimal(netAmount)));
        assertEquals(0, entry.getVatAmount().compareTo(new BigDecimal(vatAmount)));
        assertEquals(0, entry.getAmountWithVat().compareTo(new BigDecimal(amountWithVat)));
    }

    private static DebitEntry debitEntry(String unitAmount, String quantity, Vat vat) {
        FinantialEntity finantialEntity = FinantialEntity.findAll().iterator().next();
        DocumentNumberSeries documentNumberSeries =
                DocumentNumberSeries.findUniqueDefaultSeries(FinantialDocumentType.findForDebitNote(), finantialEntity);
        DebitNote debitNote = DebitNote.create(finantialEntity, getDebtAccount(), null, documentNumberSeries, ENTRY_DATE,
                ENTRY_DATE.toLocalDate(), null, Collections.emptyMap(), null, null);

        return DebitEntry.create(finantialEntity, getDebtAccount(), null, vat, new BigDecimal(unitAmount), DUE_DATE, null,
                Product.findUniqueByCode("PAGAMENTO").get(), "debt description", new BigDecimal(quantity), null, ENTRY_DATE,
                false, false, debitNote);
    }

    private static Vat vat(String code) {
        return Vat.findActiveUnique(VatType.findByCode(code), getFinatialInstitution(), ENTRY_DATE).get();
    }

    private static DebtAccount getDebtAccount() {
        return FenixFramework.getDomainRoot().getDebtAccountsSet().iterator().next();
    }

    private static FinantialInstitution getFinatialInstitution() {
        return FenixFramework.getDomainRoot().getFinantialInstitutionsSet().iterator().next();
    }
}
