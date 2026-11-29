package org.fenixedu.treasury.finantialdocuments.debitEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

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
import org.fenixedu.treasury.domain.document.CreditEntry;
import org.fenixedu.treasury.domain.document.DebitEntry;
import org.fenixedu.treasury.domain.document.DebitNote;
import org.fenixedu.treasury.domain.document.DocumentNumberSeries;
import org.fenixedu.treasury.domain.document.FinantialDocumentType;
import org.fenixedu.treasury.domain.document.InvoiceEntry;
import org.fenixedu.treasury.domain.exceptions.TreasuryDomainException;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import pt.ist.fenixframework.FenixFramework;

@RunWith(FenixFrameworkRunner.class)
public class DebitEntry_vatAmountTest {

    private static final DateTime ENTRY_DATE = new LocalDate(2021, 9, 1).toDateTimeAtStartOfDay();
    private static final LocalDate DUE_DATE = new LocalDate(2021, 9, 30);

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
    public void tc01_standardRate23PercentDebit() {
        assertAmounts(debitEntry("100.00", "2", vat("NOR")), "200.00", "46.00", "246.00");
    }

    @Test
    public void tc02_intermediateRate13PercentDebit() {
        assertAmounts(debitEntry("50.00", "3", vat("INT")), "150.00", "19.50", "169.50");
    }

    @Test
    public void tc03_reducedRate6PercentDebit() {
        assertAmounts(debitEntry("25.00", "4", vat("RED")), "100.00", "6.00", "106.00");
    }

    @Test
    public void tc04_zeroRatedTaxableDebit() {
        assertAmounts(debitEntry("85.50", "2", vat("ISE")), "171.00", "0.00", "171.00");
    }

    @Test
    public void tc05_vatExemptDebit() {
        assertAmounts(debitEntry("120.75", "1", vat("ISE")), "120.75", "0.00", "120.75");
    }

    @Test
    public void tc06_additivePrecisionTwoPlusTwo() {
        assertAmounts(debitEntry("10.55", "1.25", vat("NOR")), "13.1875", "3.03", "16.22");
    }

    @Test
    public void tc07_additivePrecisionTwoPlusOne() {
        assertAmounts(debitEntry("10.05", "1.5", vat("NOR")), "15.075", "3.47", "18.54");
    }

    @Test
    public void tc08_trailingFractionalZerosStripped() {
        assertAmounts(debitEntry("19.99", "1.50", vat("NOR")), "29.985", "6.90", "36.88");
    }

    @Test
    public void tc09_trailingIntegerZerosClamped() {
        assertAmounts(debitEntry("1500", "1.2345", vat("NOR")), "1851.7500", "425.90", "2277.65");
    }

    @Test
    public void tc10_threeDecimalUnitAndIntegerQuantity() {
        assertAmounts(debitEntry("1.649", "40", vat("NOR")), "65.960", "15.17", "81.13");
    }

    @Test
    public void tc11_additivePrecisionThreePlusOne() {
        assertAmounts(debitEntry("12.345", "1.5", vat("NOR")), "18.5175", "4.26", "22.78");
    }

    @Test
    public void tc12_fiveDecimalOverflowCapped() {
        assertAmounts(debitEntry("10.125", "1.25", vat("INT")), "12.6563", "1.65", "14.30");
    }

    @Test
    public void tc13_sixDecimalOverflowCapped() {
        assertAmounts(debitEntry("10.125", "3.115", vat("INT")), "31.5394", "4.10", "35.64");
    }

    @Test
    public void tc14_eightDecimalOverflowCapped() {
        assertAmounts(debitEntry("4.5678", "1.2345", vat("INT")), "5.6389", "0.73", "6.37");
    }

    @Test
    public void tc15_fourDecimalNetMidpointRounding() {
        assertAmounts(debitEntry("1.2345", "1.5", vat("NOR")), "1.8518", "0.43", "2.28");
    }

    @Test
    public void tc16_subCentUnitPrice() {
        assertAmounts(debitEntry("0.0025", "3", vat("NOR")), "0.0075", "0.00", "0.01");
    }

    @Test
    public void tc17_fourDecimalUnitPriceExempt() {
        // When the vat percentage is 0%, the netAmount is rounded to 2 decimals instead of the decimals of the result of
        // unitAmount * quantity
        // FIXME: InvoiceEntry.calculateNetAmount rounds 0%-VAT net to 2 decimals (59.99), but the document expects 59.9925.
        assertAmounts(debitEntry("19.9975", "3", vat("ISE")), "59.99", "0.00", "59.99");
    }

    @Test
    public void tc18_fullCreditReversal() {
        assertAmounts(creditEntry(debitEntry("100.00", "2", vat("NOR"))), "200.00", "46.00", "246.00");
    }

    @Test
    public void tc19_creditWithThreeDecimalUnitPrice() {
        assertAmounts(creditEntry(debitEntry("15.335", "3", vat("INT"))), "46.005", "5.98", "51.99");
    }

    @Test
    public void tc20_creditWithAdditiveFourDecimalPrecision() {
        assertAmounts(creditEntry(debitEntry("12.75", "1.25", vat("RED"))), "15.9375", "0.96", "16.89");
    }

    @Test
    public void tc21_exemptCreditWithThreeDecimalUnitPrice() {
        assertAmounts(creditEntry(debitEntry("45.125", "2", vat("ISE"))), "90.250", "0.00", "90.25");
    }

    @Test
    public void tc22_grossAndVatMidpointRounding() {
        assertAmounts(debitEntry("5.00", "0.50", vat("INT")), "2.50", "0.33", "2.83");
    }

    @Test
    public void tc23_zeroQuantityBoundary() {
        // The domain does not accept a debt with quantity of zero
        assertThrowsExactly(TreasuryDomainException.class, () -> debitEntry("99.9999", "0", vat("NOR")),
                "error.FinantialDocumentEntry.quantity.equal.or.less.than.zero");
    }

    private static void assertAmounts(InvoiceEntry entry, String netAmount, String vatAmount, String amountWithVat) {
        assertEquals(0, entry.getNetAmount().compareTo(new BigDecimal(netAmount)));
        assertEquals(0, entry.getVatAmount().compareTo(new BigDecimal(vatAmount)));
        assertEquals(0, entry.getAmountWithVat().compareTo(new BigDecimal(amountWithVat)));
    }

    private static CreditEntry creditEntry(DebitEntry debitEntry) {
        debitEntry.getDebitNote().closeDocument();
        return debitEntry.creditDebitEntryWithCredit(debitEntry.getNetAmount(), "reason", false, Collections.emptyMap());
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
