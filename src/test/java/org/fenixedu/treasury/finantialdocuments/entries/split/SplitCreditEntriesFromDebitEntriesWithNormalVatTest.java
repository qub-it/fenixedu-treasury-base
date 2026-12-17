package org.fenixedu.treasury.finantialdocuments.entries.split;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.fenixedu.treasury.base.BasicTreasuryUtils;
import org.fenixedu.treasury.base.FenixFrameworkRunner;
import org.fenixedu.treasury.domain.AdhocCustomer;
import org.fenixedu.treasury.domain.Customer;
import org.fenixedu.treasury.domain.CustomerType;
import org.fenixedu.treasury.domain.FinantialEntity;
import org.fenixedu.treasury.domain.FinantialInstitution;
import org.fenixedu.treasury.domain.PaymentMethod;
import org.fenixedu.treasury.domain.Product;
import org.fenixedu.treasury.domain.Vat;
import org.fenixedu.treasury.domain.VatType;
import org.fenixedu.treasury.domain.debt.DebtAccount;
import org.fenixedu.treasury.domain.document.CreditEntry;
import org.fenixedu.treasury.domain.document.DebitEntry;
import org.fenixedu.treasury.domain.document.DebitNote;
import org.fenixedu.treasury.domain.document.DocumentNumberSeries;
import org.fenixedu.treasury.domain.document.FinantialDocumentType;
import org.fenixedu.treasury.domain.document.InvoiceEntry;
import org.fenixedu.treasury.domain.document.SettlementNote;
import org.fenixedu.treasury.dto.SettlementNoteBean;
import org.fenixedu.treasury.dto.SettlementNoteBean.PaymentEntryBean;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import pt.ist.fenixframework.FenixFramework;

@RunWith(FenixFrameworkRunner.class)
public class SplitCreditEntriesFromDebitEntriesWithNormalVatTest {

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
        assertSplitAmounts("4.99", "0.01", "0.0081", "0.0081", "0.00", "4.0569", "4.0569", "0.93");
    }

    @Test
    public void tc02_splitAlmostThreeQuartersOfAmount() {
        assertSplitAmounts("4.01", "0.99", "0.8048", "0.8048", "0.19", "3.2602", "3.2602", "0.75");
    }

    @Test
    public void tc03_splitHalfOfAmount() {
        assertSplitAmounts("2.50", "2.50", "2.0325", "2.0325", "0.47", "2.0325", "2.0325", "0.47");
    }

    @Test
    public void tc04_splitIntermediateAmount() {
        assertSplitAmounts("1.99", "3.01", "2.4471", "2.4471", "0.56", "1.6179", "1.6179", "0.37");
    }

    @Test
    public void tc05_splitSmallestAmount() {
        assertSplitAmounts("0.01", "4.99", "4.0569", "4.0569", "0.93", "0.0081", "0.0081", "0.00");
    }

    private static void assertSplitAmounts(String splitAmountWithVat, String reimbursedAmount, String reimbursedUnitAmount,
            String reimbursedNetAmount, String reimbursedVatAmount, String splitUnitAmount, String splitNetAmount,
            String splitVatAmount) {
        DebitEntry debitEntry = debitEntry(UNIT_AMOUNT, "1", vat("NOR"));
        assertAmounts(debitEntry, UNIT_AMOUNT, UNIT_AMOUNT, "0.93", "5.00", "5.00");

        payDebitEntryFully(debitEntry);
        assertAmounts(debitEntry, UNIT_AMOUNT, UNIT_AMOUNT, "0.93", "5.00", "0.00");

        annulDebitNote(debitEntry);

        assertEquals(1, debitEntry.getCreditEntriesSet().size());
        CreditEntry creditEntry = debitEntry.getCreditEntriesSet().iterator().next();
        assertTrue(creditEntry.getCreditNote().isPreparing());
        assertAmounts(creditEntry, UNIT_AMOUNT, UNIT_AMOUNT, "0.93", "5.00", "5.00");

        Set<CreditEntry> existingCreditEntries = new HashSet<>(debitEntry.getCreditEntriesSet());

        reimbursePartially(creditEntry, reimbursedAmount);

        assertEquals(2, debitEntry.getCreditEntriesSet().size());
        CreditEntry splittedCreditEntry = debitEntry.getCreditEntriesSet().stream()
                .filter(entry -> !existingCreditEntries.contains(entry)).findFirst().get();

        assertAmounts(creditEntry, reimbursedUnitAmount, reimbursedNetAmount, reimbursedVatAmount, reimbursedAmount, "0.00");
        assertAmounts(splittedCreditEntry, splitUnitAmount, splitNetAmount, splitVatAmount, splitAmountWithVat,
                splitAmountWithVat);
        assertTrue(debitEntry.getCreditEntriesSet().contains(splittedCreditEntry));
    }

    private static void assertAmounts(InvoiceEntry entry, String unitAmount, String netAmount, String vatAmount,
            String amountWithVat, String openAmount) {
        assertEquals(0, entry.getAmount().compareTo(new BigDecimal(unitAmount)));
        assertEquals(0, entry.getNetAmount().compareTo(new BigDecimal(netAmount)));
        assertEquals(0, entry.getVatAmount().compareTo(new BigDecimal(vatAmount)));
        assertEquals(0, entry.getAmountWithVat().compareTo(new BigDecimal(amountWithVat)));
        assertEquals(0, entry.getOpenAmount().compareTo(new BigDecimal(openAmount)));
    }

    private static void payDebitEntryFully(DebitEntry debitEntry) {
        SettlementNoteBean bean = new SettlementNoteBean(debitEntry.getDebtAccount(), false, false);
        FinantialEntity finantialEntity = debitEntry.getFinantialEntity();
        bean.setDocNumSeries(DocumentNumberSeries.findUniqueDefaultSeries(FinantialDocumentType.findForSettlementNote(),
                finantialEntity));
        bean.setFinantialEntity(finantialEntity);
        bean.setDate(ENTRY_DATE);
        bean.getInvoiceEntryBean(debitEntry).setIncluded(true);
        bean.getPaymentEntries().add(new PaymentEntryBean(new BigDecimal("5.00"), PaymentMethod.findByCode("NU"), null));
        SettlementNote.createSettlementNote(bean);
    }

    private static void annulDebitNote(DebitEntry debitEntry) {
        debitEntry.getDebitNote().anullDebitNoteWithCreditNote("test", false);
    }

    private static void reimbursePartially(CreditEntry creditEntry, String amountWithVat) {
        DebtAccount debtAccount = creditEntry.getDebtAccount();
        FinantialEntity finantialEntity = creditEntry.getFinantialEntity();
        SettlementNoteBean bean = new SettlementNoteBean(debtAccount, true, false);
        bean.setDocNumSeries(DocumentNumberSeries.findUniqueDefaultSeries(FinantialDocumentType.findForReimbursementNote(),
                finantialEntity));
        bean.setFinantialEntity(finantialEntity);
        bean.setDate(ENTRY_DATE);
        bean.getCreditEntries().stream().filter(entry -> entry.getInvoiceEntry() == creditEntry).forEach(entry -> {
            entry.setIncluded(true);
            entry.setSettledAmount(new BigDecimal(amountWithVat));
        });
        bean.getPaymentEntries().add(new PaymentEntryBean(new BigDecimal(amountWithVat), PaymentMethod.findByCode("NU"), null));
        SettlementNote.createSettlementNote(bean);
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
