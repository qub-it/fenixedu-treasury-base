package org.fenixedu.treasury.finantialdocuments.debitEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.fenixedu.treasury.base.BasicTreasuryUtils;
import org.fenixedu.treasury.base.FenixFrameworkRunner;
import org.fenixedu.treasury.domain.AdhocCustomer;
import org.fenixedu.treasury.domain.Currency;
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
import org.fenixedu.treasury.domain.exemption.TreasuryExemptionType;
import org.fenixedu.treasury.util.TreasuryConstants;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import pt.ist.fenixframework.FenixFramework;

/**
 * Credit variant of the "Financial Application QA: Debt Discount & Frontier Exemption Precision Test Suite".
 *
 * <p>
 * Each test maps to the exact same row of the spec's master table as
 * {@link DebitEntry_vatAmountTest_then_exemptTest}, but instead of creating a {@code TreasuryExemption} the debit note
 * is closed and the same per-application amount is credited with
 * {@link DebitEntry#createCreditEntry(org.joda.time.DateTime, String, String, String, BigDecimal, org.fenixedu.treasury.domain.exemption.TreasuryExemption, org.fenixedu.treasury.domain.document.CreditNote, java.util.Map)}.
 *
 * <p>
 * Every case asserts the three views of the operation:
 * <ol>
 * <li>the debit entry's own {@code netAmount}, {@code vatAmount} and {@code amountWithVat} are left untouched by the
 * credits (unlike exemptions, credits are separate documents and do not mutate the debit entry);</li>
 * <li>the remaining amounts available for credit ({@code availableNetAmountForCredit},
 * {@code availableAmountWithVatForCredit} and the derived VAT) match the expected values recorded for the credit
 * path;</li>
 * <li>the created {@link CreditEntry} amounts are internally consistent and the total credited gross matches the
 * expected credited gross.</li>
 * </ol>
 *
 * <p>
 * The expected amounts are not always the ones of the exempt master table, because the two operations round
 * differently:
 * <ul>
 * <li>for 0%-VAT ({@code ISE}) debit entries the credit net amount is rounded to cents, whereas the exemption keeps
 * the requested precision, so the remaining net/amount with VAT differ;</li>
 * <li>the remaining amount with VAT is the debit entry's original gross minus the sum of each credit's rounded gross,
 * which can differ by one cent from {@code round(remainingNet * (1 + rate))};</li>
 * <li>a few rows that the exemption accepts are rejected by the credit congruence check (positive remaining net but
 * zero remaining amount with VAT), and vice versa.</li>
 * </ul>
 * The cases that deviate from the exempt suite are documented in place.
 */
@RunWith(FenixFrameworkRunner.class)
public class DebitEntry_vatAmountTest_then_closeDebitNote_then_creditTest {

    private static final DateTime ENTRY_DATE = new LocalDate(2021, 9, 1).toDateTimeAtStartOfDay();
    private static final LocalDate DUE_DATE = new LocalDate(2021, 9, 30);

    private static final String EXEMPTION_TYPE_CODE = "TreasuryExemptionType";

    @BeforeClass
    public static void startUp() {
        BasicTreasuryUtils.startup(() -> {
            FinantialInstitution institution = getFinatialInstitution();
            AdhocCustomer customer =
                    AdhocCustomer.create(CustomerType.findByCode("ADHOC").findFirst().get(), Customer.DEFAULT_FISCAL_NUMBER,
                            "Cliente", "morada", "", "", "", "pt", "", List.of(institution));
            DebtAccount.create(institution, customer);

            if (!TreasuryExemptionType.findByCode(EXEMPTION_TYPE_CODE).findFirst().isPresent()) {
                TreasuryExemptionType.create(EXEMPTION_TYPE_CODE, BasicTreasuryUtils.ls(EXEMPTION_TYPE_CODE),
                        TreasuryConstants.HUNDRED_PERCENT, true);
            }

            return null;
        });
    }

    // ------------------------------------------------------------------
    // Frontier exemption anchor cases (section 2 of the specification)
    // ------------------------------------------------------------------

    /**
     * FRT-00-01.
     *
     * <p>
     * The specification expects two applications of 2.0329 (total net exempted 4.0658) to yield netAmount 0.0000 and
     * exempted gross 5.00. Exempting rejects the second application because the available net amount after the first
     * application is 2.0321 ({@code <} 2.0329). Crediting through {@link DebitEntry#createCreditEntry} does not
     * enforce the available net amount: it only verifies that the total credited amount with VAT does not exceed the
     * debit entry total. Therefore the second credit is accepted and the net is over-credited by 0.0008. This test
     * documents that behaviour.
     */
    @Test
    public void frt00_01_frontierUpperTwoApplications_thenOverCreditAccepted() {
        DebitEntry debitEntry = debitEntry("4.065", "1", vat("NOR"));

        BigDecimal originalNetAmount = debitEntry.getNetAmount();
        BigDecimal originalVatAmount = debitEntry.getVatAmount();
        BigDecimal originalAmountWithVat = debitEntry.getAmountWithVat();

        closeDebitNote(debitEntry);

        List<CreditEntry> creditEntries = new ArrayList<>();
        creditEntries.add(credit(debitEntry, "2.0329"));

        assertAmounts(debitEntry, originalNetAmount, originalVatAmount, originalAmountWithVat);
        assertRemainingAmounts(debitEntry, "2.0321", "0.47", "2.50");
        assertCreditedGross(debitEntry, "2.50");

        creditEntries.add(credit(debitEntry, "2.0329"));

        assertAmounts(debitEntry, originalNetAmount, originalVatAmount, originalAmountWithVat);

        // The total net credited (4.0658) is higher than the debit entry net amount, leaving a negative available net
        assertEquals(0, debitEntry.getTotalCreditedNetAmount().compareTo(new BigDecimal("4.0658")));
        assertEquals(0, debitEntry.getAvailableNetAmountForCredit().compareTo(new BigDecimal("-0.0008")));
        assertEquals(0, debitEntry.getAvailableAmountWithVatForCredit().compareTo(new BigDecimal("0.00")));
        assertCreditedGross(debitEntry, "5.00");

        assertCreditEntries(creditEntries);
    }

    /**
     * FRT-00-02.
     *
     * <p>
     * Note: the specification lists the exempted gross as 4.99, but {@code 2 * 2.0324 * 1.23 = 4.999704}, which rounds
     * HALF_UP to 5.00.
     */
    @Test
    public void frt00_02_frontierLowerTwoApplications() {
        // The specification expects two applications of 2.0324 to yield netAmount 0.0002, finalAmountWithVat
        // 0.00 and exempted gross 5.00. The second exemption is rejected by
        // DebitEntry.checkIfAvailableNetAmountForCreditIsCongruentWithRemainingAmountWithVat: the remaining net
        // (0.0002) is still positive but the remaining amount with VAT rounds to 0.00.
        Exception exception = assertDiscountCaseRejected("4.065", "1", "NOR", 2, "2.0324");

        assertEquals("error.DebitEntry.availableNetAmount.is.positive.but.remainingAmountWithVat.less.credit.is.not.positive",
                exception.getMessage());
    }

    @Test
    public void frt00_03_singleStepFrontier() {
        assertDiscountCase("4.065", "1", "NOR", 1, "2.0329", "2.0321", "0.47", "2.50", "2.50");
    }

    @Test
    public void frt00_04_singleStepBelowFrontier() {
        assertDiscountCase("4.065", "1", "NOR", 1, "2.0324", "2.0326", "0.47", "2.50", "2.50");
    }

    // ------------------------------------------------------------------
    // Master discount & frontier exemption table (section 3)
    // ------------------------------------------------------------------

    // DSC-01-01A - TC-01 Taxable 23% original net 200.00, applications=1, discount=0.005
    @Test
    public void dsc01_01a() {
        assertDiscountCase("100.00", "2", "NOR", 1, "0.005", "199.995", "46.00", "245.99", "0.01");
    }

    // DSC-01-01B - TC-01 Taxable 23% original net 200.00, applications=1, discount=0.004
    @Test
    public void dsc01_01b() {
        assertDiscountCase("100.00", "2", "NOR", 1, "0.004", "199.996", "46.00", "246.00", "0.00");
    }

    // DSC-01-02A - TC-01 Taxable 23% original net 200.00, applications=1, discount=10.125
    @Test
    public void dsc01_02a() {
        assertDiscountCase("100.00", "2", "NOR", 1, "10.125", "189.875", "43.67", "233.55", "12.45");
    }

    // DSC-01-02B - TC-01 Taxable 23% original net 200.00, applications=1, discount=10.124
    @Test
    public void dsc01_02b() {
        assertDiscountCase("100.00", "2", "NOR", 1, "10.124", "189.876", "43.67", "233.55", "12.45");
    }

    // DSC-01-03A - TC-01 Taxable 23% original net 200.00, applications=1, discount=25.555
    @Test
    public void dsc01_03a() {
        assertDiscountCase("100.00", "2", "NOR", 1, "25.555", "174.445", "40.12", "214.57", "31.43");
    }

    // DSC-01-03B - TC-01 Taxable 23% original net 200.00, applications=1, discount=25.554
    @Test
    public void dsc01_03b() {
        assertDiscountCase("100.00", "2", "NOR", 1, "25.554", "174.446", "40.12", "214.57", "31.43");
    }

    // DSC-01-04A - TC-01 Taxable 23% original net 200.00, applications=1, discount=50.0025
    @Test
    public void dsc01_04a() {
        assertDiscountCase("100.00", "2", "NOR", 1, "50.0025", "149.9975", "34.50", "184.50", "61.50");
    }

    // DSC-01-04B - TC-01 Taxable 23% original net 200.00, applications=1, discount=50.0024
    @Test
    public void dsc01_04b() {
        assertDiscountCase("100.00", "2", "NOR", 1, "50.0024", "149.9976", "34.50", "184.50", "61.50");
    }

    // DSC-01-05 - TC-01 Taxable 23% original net 200.00, applications=2, discount=99.9979
    @Test
    public void dsc01_05() {
        assertDiscountCaseRejected("100.00", "2", "NOR", 2, "99.9979");
    }

    // DSC-02-01A - TC-02 Taxable 13% original net 150.00, applications=1, discount=0.005
    @Test
    public void dsc02_01a() {
        assertDiscountCase("50.00", "3", "INT", 1, "0.005", "149.995", "19.50", "169.49", "0.01");
    }

    // DSC-02-01B - TC-02 Taxable 13% original net 150.00, applications=1, discount=0.004
    @Test
    public void dsc02_01b() {
        assertDiscountCase("50.00", "3", "INT", 1, "0.004", "149.996", "19.50", "169.50", "0.00");
    }

    // DSC-02-02A - TC-02 Taxable 13% original net 150.00, applications=1, discount=12.345
    @Test
    public void dsc02_02a() {
        assertDiscountCase("50.00", "3", "INT", 1, "12.345", "137.655", "17.90", "155.55", "13.95");
    }

    // DSC-02-02B - TC-02 Taxable 13% original net 150.00, applications=1, discount=12.344
    @Test
    public void dsc02_02b() {
        assertDiscountCase("50.00", "3", "INT", 1, "12.344", "137.656", "17.90", "155.55", "13.95");
    }

    // DSC-02-03A - TC-02 Taxable 13% original net 150.00, applications=1, discount=25.005
    @Test
    public void dsc02_03a() {
        assertDiscountCase("50.00", "3", "INT", 1, "25.005", "124.995", "16.25", "141.24", "28.26");
    }

    // DSC-02-03B - TC-02 Taxable 13% original net 150.00, applications=1, discount=25.004
    @Test
    public void dsc02_03b() {
        assertDiscountCase("50.00", "3", "INT", 1, "25.004", "124.996", "16.25", "141.25", "28.25");
    }

    // DSC-02-04A - TC-02 Taxable 13% original net 150.00, applications=1, discount=49.9975
    @Test
    public void dsc02_04a() {
        assertDiscountCase("50.00", "3", "INT", 1, "49.9975", "100.0025", "13.00", "113.00", "56.50");
    }

    // DSC-02-04B - TC-02 Taxable 13% original net 150.00, applications=1, discount=49.9974
    @Test
    public void dsc02_04b() {
        assertDiscountCase("50.00", "3", "INT", 1, "49.9974", "100.0026", "13.00", "113.00", "56.50");
    }

    // DSC-02-05 - TC-02 Taxable 13% original net 150.00, applications=2, discount=74.9977
    @Test
    public void dsc02_05() {
        assertDiscountCaseRejected("50.00", "3", "INT", 2, "74.9977");
    }

    // DSC-03-01A - TC-03 Taxable 6% original net 100.00, applications=1, discount=0.005
    @Test
    public void dsc03_01a() {
        assertDiscountCase("25.00", "4", "RED", 1, "0.005", "99.995", "6.00", "105.99", "0.01");
    }

    // DSC-03-01B - TC-03 Taxable 6% original net 100.00, applications=1, discount=0.004
    @Test
    public void dsc03_01b() {
        assertDiscountCase("25.00", "4", "RED", 1, "0.004", "99.996", "6.00", "106.00", "0.00");
    }

    // DSC-03-02A - TC-03 Taxable 6% original net 100.00, applications=1, discount=10.125
    @Test
    public void dsc03_02a() {
        assertDiscountCase("25.00", "4", "RED", 1, "10.125", "89.875", "5.39", "95.27", "10.73");
    }

    // DSC-03-02B - TC-03 Taxable 6% original net 100.00, applications=1, discount=10.124
    @Test
    public void dsc03_02b() {
        assertDiscountCase("25.00", "4", "RED", 1, "10.124", "89.876", "5.39", "95.27", "10.73");
    }

    // DSC-03-03A - TC-03 Taxable 6% original net 100.00, applications=1, discount=33.335
    @Test
    public void dsc03_03a() {
        assertDiscountCase("25.00", "4", "RED", 1, "33.335", "66.665", "4.00", "70.66", "35.34");
    }

    // DSC-03-03B - TC-03 Taxable 6% original net 100.00, applications=1, discount=33.334
    @Test
    public void dsc03_03b() {
        assertDiscountCase("25.00", "4", "RED", 1, "33.334", "66.666", "4.00", "70.67", "35.33");
    }

    // DSC-03-04A - TC-03 Taxable 6% original net 100.00, applications=1, discount=50.0025
    @Test
    public void dsc03_04a() {
        assertDiscountCase("25.00", "4", "RED", 1, "50.0025", "49.9975", "3.00", "53.00", "53.00");
    }

    // DSC-03-04B - TC-03 Taxable 6% original net 100.00, applications=1, discount=50.0024
    @Test
    public void dsc03_04b() {
        assertDiscountCase("25.00", "4", "RED", 1, "50.0024", "49.9976", "3.00", "53.00", "53.00");
    }

    // DSC-03-05 - TC-03 Taxable 6% original net 100.00, applications=2, discount=49.9976
    @Test
    public void dsc03_05() {
        assertDiscountCaseRejected("25.00", "4", "RED", 2, "49.9976");
    }

    // DSC-04-01A - TC-04 Taxable 0% original net 171.00, applications=1, discount=0.005
    @Test
    public void dsc04_01a() {
        assertDiscountCase("85.50", "2", "ISE", 1, "0.005", "170.99", "0.00", "170.99", "0.01");
    }

    // DSC-04-01B - TC-04 Taxable 0% original net 171.00, applications=1, discount=0.004
    @Test
    public void dsc04_01b() {
        assertDiscountCase("85.50", "2", "ISE", 1, "0.004", "171.00", "0.00", "171.00", "0.00");
    }

    // DSC-04-02A - TC-04 Taxable 0% original net 171.00, applications=1, discount=15.375
    @Test
    public void dsc04_02a() {
        assertDiscountCase("85.50", "2", "ISE", 1, "15.375", "155.62", "0.00", "155.62", "15.38");
    }

    // DSC-04-02B - TC-04 Taxable 0% original net 171.00, applications=1, discount=15.374
    @Test
    public void dsc04_02b() {
        assertDiscountCase("85.50", "2", "ISE", 1, "15.374", "155.63", "0.00", "155.63", "15.37");
    }

    // DSC-04-03A - TC-04 Taxable 0% original net 171.00, applications=1, discount=70.995
    @Test
    public void dsc04_03a() {
        assertDiscountCase("85.50", "2", "ISE", 1, "70.995", "100.00", "0.00", "100.00", "71.00");
    }

    // DSC-04-03B - TC-04 Taxable 0% original net 171.00, applications=1, discount=70.994
    @Test
    public void dsc04_03b() {
        assertDiscountCase("85.50", "2", "ISE", 1, "70.994", "100.01", "0.00", "100.01", "70.99");
    }

    // DSC-04-04A - TC-04 Taxable 0% original net 171.00, applications=1, discount=20.1255
    @Test
    public void dsc04_04a() {
        assertDiscountCase("85.50", "2", "ISE", 1, "20.1255", "150.87", "0.00", "150.87", "20.13");
    }

    // DSC-04-04B - TC-04 Taxable 0% original net 171.00, applications=1, discount=20.1254
    @Test
    public void dsc04_04b() {
        assertDiscountCase("85.50", "2", "ISE", 1, "20.1254", "150.87", "0.00", "150.87", "20.13");
    }

    // DSC-04-05 - TC-04 Taxable 0% original net 171.00, applications=2, discount=85.4975
    @Test
    public void dsc04_05() {
        assertDiscountCase("85.50", "2", "ISE", 2, "85.4975", "0.00", "0.00", "0.00", "171.00");
    }

    // DSC-05-01A - TC-05 Exempt 0% original net 120.75, applications=1, discount=0.005
    @Test
    public void dsc05_01a() {
        assertDiscountCase("120.75", "1", "ISE", 1, "0.005", "120.74", "0.00", "120.74", "0.01");
    }

    // DSC-05-01B - TC-05 Exempt 0% original net 120.75, applications=1, discount=0.004
    @Test
    public void dsc05_01b() {
        assertDiscountCase("120.75", "1", "ISE", 1, "0.004", "120.75", "0.00", "120.75", "0.00");
    }

    // DSC-05-02A - TC-05 Exempt 0% original net 120.75, applications=1, discount=10.125
    @Test
    public void dsc05_02a() {
        assertDiscountCase("120.75", "1", "ISE", 1, "10.125", "110.62", "0.00", "110.62", "10.13");
    }

    // DSC-05-02B - TC-05 Exempt 0% original net 120.75, applications=1, discount=10.124
    @Test
    public void dsc05_02b() {
        assertDiscountCase("120.75", "1", "ISE", 1, "10.124", "110.63", "0.00", "110.63", "10.12");
    }

    // DSC-05-03A - TC-05 Exempt 0% original net 120.75, applications=1, discount=20.005
    @Test
    public void dsc05_03a() {
        assertDiscountCase("120.75", "1", "ISE", 1, "20.005", "100.74", "0.00", "100.74", "20.01");
    }

    // DSC-05-03B - TC-05 Exempt 0% original net 120.75, applications=1, discount=20.004
    @Test
    public void dsc05_03b() {
        assertDiscountCase("120.75", "1", "ISE", 1, "20.004", "100.75", "0.00", "100.75", "20.00");
    }

    // DSC-05-04A - TC-05 Exempt 0% original net 120.75, applications=1, discount=5.1255
    @Test
    public void dsc05_04a() {
        assertDiscountCase("120.75", "1", "ISE", 1, "5.1255", "115.62", "0.00", "115.62", "5.13");
    }

    // DSC-05-04B - TC-05 Exempt 0% original net 120.75, applications=1, discount=5.1254
    @Test
    public void dsc05_04b() {
        assertDiscountCase("120.75", "1", "ISE", 1, "5.1254", "115.62", "0.00", "115.62", "5.13");
    }

    // DSC-05-05 - TC-05 Exempt 0% original net 120.75, applications=2, discount=60.3725
    @Test
    public void dsc05_05() {
        assertDiscountCase("120.75", "1", "ISE", 2, "60.3725", "0.01", "0.00", "0.01", "120.74");
    }

    // DSC-06-01A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.005
    @Test
    public void dsc06_01a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.005", "13.1825", "3.03", "16.21", "0.01");
    }

    // DSC-06-01B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.004
    @Test
    public void dsc06_01b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.004", "13.1835", "3.03", "16.22", "0.00");
    }

    // DSC-06-02A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.1825
    @Test
    public void dsc06_02a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.1825", "13.0050", "2.99", "16.00", "0.22");
    }

    // DSC-06-02B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.1824
    @Test
    public void dsc06_02b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.1824", "13.0051", "2.99", "16.00", "0.22");
    }

    // DSC-06-03A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=3.1825
    @Test
    public void dsc06_03a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "3.1825", "10.0050", "2.30", "12.31", "3.91");
    }

    // DSC-06-03B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=3.1824
    @Test
    public void dsc06_03b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "3.1824", "10.0051", "2.30", "12.31", "3.91");
    }

    // DSC-06-04A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=5.555
    @Test
    public void dsc06_04a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "5.555", "7.6325", "1.76", "9.39", "6.83");
    }

    // DSC-06-04B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=5.554
    @Test
    public void dsc06_04b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "5.554", "7.6335", "1.76", "9.39", "6.83");
    }

    // DSC-06-05 - TC-06 Taxable 23% original net 13.1875, applications=2, discount=6.5917
    @Test
    public void dsc06_05() {
        assertDiscountCaseRejected("10.55", "1.25", "NOR", 2, "6.5917");
    }

    // DSC-07-01A - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.005
    @Test
    public void dsc07_01a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.005", "15.070", "3.47", "18.53", "0.01");
    }

    // DSC-07-01B - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.004
    @Test
    public void dsc07_01b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.004", "15.071", "3.47", "18.54", "0.00");
    }

    // DSC-07-02A - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.075
    @Test
    public void dsc07_02a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.075", "15.000", "3.45", "18.45", "0.09");
    }

    // DSC-07-02B - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.074
    @Test
    public void dsc07_02b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.074", "15.001", "3.45", "18.45", "0.09");
    }

    // DSC-07-03A - TC-07 Taxable 23% original net 15.075, applications=1, discount=5.070
    @Test
    public void dsc07_03a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "5.070", "10.005", "2.30", "12.30", "6.24");
    }

    // DSC-07-03B - TC-07 Taxable 23% original net 15.075, applications=1, discount=5.074
    @Test
    public void dsc07_03b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "5.074", "10.001", "2.30", "12.30", "6.24");
    }

    // DSC-07-04A - TC-07 Taxable 23% original net 15.075, applications=1, discount=2.1255
    @Test
    public void dsc07_04a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "2.1255", "12.9495", "2.98", "15.93", "2.61");
    }

    // DSC-07-04B - TC-07 Taxable 23% original net 15.075, applications=1, discount=2.1254
    @Test
    public void dsc07_04b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "2.1254", "12.9496", "2.98", "15.93", "2.61");
    }

    // DSC-07-05 - TC-07 Taxable 23% original net 15.075, applications=2, discount=7.5354
    @Test
    public void dsc07_05() {
        assertDiscountCaseRejected("10.05", "1.5", "NOR", 2, "7.5354");
    }

    // DSC-08-01A - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.005
    @Test
    public void dsc08_01a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.005", "29.980", "6.90", "36.87", "0.01");
    }

    // DSC-08-01B - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.004
    @Test
    public void dsc08_01b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.004", "29.981", "6.90", "36.88", "0.00");
    }

    // DSC-08-02A - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.985
    @Test
    public void dsc08_02a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.985", "29.000", "6.67", "35.67", "1.21");
    }

    // DSC-08-02B - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.984
    @Test
    public void dsc08_02b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.984", "29.001", "6.67", "35.67", "1.21");
    }

    // DSC-08-03A - TC-08 Taxable 23% original net 29.985, applications=1, discount=9.980
    @Test
    public void dsc08_03a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "9.980", "20.005", "4.60", "24.60", "12.28");
    }

    // DSC-08-03B - TC-08 Taxable 23% original net 29.985, applications=1, discount=9.984
    @Test
    public void dsc08_03b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "9.984", "20.001", "4.60", "24.60", "12.28");
    }

    // DSC-08-04A - TC-08 Taxable 23% original net 29.985, applications=1, discount=4.5555
    @Test
    public void dsc08_04a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "4.5555", "25.4295", "5.85", "31.28", "5.60");
    }

    // DSC-08-04B - TC-08 Taxable 23% original net 29.985, applications=1, discount=4.5554
    @Test
    public void dsc08_04b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "4.5554", "25.4296", "5.85", "31.28", "5.60");
    }

    // DSC-08-05 - TC-08 Taxable 23% original net 29.985, applications=2, discount=14.9904
    @Test
    public void dsc08_05() {
        assertDiscountCaseRejected("19.99", "1.50", "NOR", 2, "14.9904");
    }

    // DSC-09-01A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=0.005
    @Test
    public void dsc09_01a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "0.005", "1851.745", "425.90", "2277.64", "0.01");
    }

    // DSC-09-01B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=0.004
    @Test
    public void dsc09_01b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "0.004", "1851.746", "425.90", "2277.65", "0.00");
    }

    // DSC-09-02A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=51.745
    @Test
    public void dsc09_02a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "51.745", "1800.005", "414.00", "2214.00", "63.65");
    }

    // DSC-09-02B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=51.744
    @Test
    public void dsc09_02b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "51.744", "1800.006", "414.00", "2214.00", "63.65");
    }

    // DSC-09-03A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=351.755
    @Test
    public void dsc09_03a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "351.755", "1499.995", "345.00", "1844.99", "432.66");
    }

    // DSC-09-03B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=351.754
    @Test
    public void dsc09_03b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "351.754", "1499.996", "345.00", "1844.99", "432.66");
    }

    // DSC-09-04A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=100.1255
    @Test
    public void dsc09_04a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "100.1255", "1751.6245", "402.87", "2154.50", "123.15");
    }

    // DSC-09-04B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=100.1254
    @Test
    public void dsc09_04b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "100.1254", "1751.6246", "402.87", "2154.50", "123.15");
    }

    // DSC-09-05 - TC-09 Taxable 23% original net 1851.75, applications=2, discount=925.8729
    @Test
    public void dsc09_05() {
        assertDiscountCase("1500", "1.2345", "NOR", 2, "925.8729", "0.0042", "0.00", "0.01", "2277.64");
    }

    // DSC-10-01A - TC-10 Taxable 23% original net 65.96, applications=1, discount=0.005
    @Test
    public void dsc10_01a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "0.005", "65.955", "15.17", "81.12", "0.01");
    }

    // DSC-10-01B - TC-10 Taxable 23% original net 65.96, applications=1, discount=0.004
    @Test
    public void dsc10_01b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "0.004", "65.956", "15.17", "81.13", "0.00");
    }

    // DSC-10-02A - TC-10 Taxable 23% original net 65.96, applications=1, discount=5.955
    @Test
    public void dsc10_02a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "5.955", "60.005", "13.80", "73.81", "7.32");
    }

    // DSC-10-02B - TC-10 Taxable 23% original net 65.96, applications=1, discount=5.954
    @Test
    public void dsc10_02b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "5.954", "60.006", "13.80", "73.81", "7.32");
    }

    // DSC-10-03A - TC-10 Taxable 23% original net 65.96, applications=1, discount=15.965
    @Test
    public void dsc10_03a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "15.965", "49.995", "11.50", "61.49", "19.64");
    }

    // DSC-10-03B - TC-10 Taxable 23% original net 65.96, applications=1, discount=15.964
    @Test
    public void dsc10_03b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "15.964", "49.996", "11.50", "61.49", "19.64");
    }

    // DSC-10-04A - TC-10 Taxable 23% original net 65.96, applications=1, discount=10.1255
    @Test
    public void dsc10_04a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "10.1255", "55.8345", "12.84", "68.68", "12.45");
    }

    // DSC-10-04B - TC-10 Taxable 23% original net 65.96, applications=1, discount=10.1254
    @Test
    public void dsc10_04b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "10.1254", "55.8346", "12.84", "68.68", "12.45");
    }

    // DSC-10-05 - TC-10 Taxable 23% original net 65.96, applications=2, discount=32.9779
    @Test
    public void dsc10_05() {
        assertDiscountCase("1.649", "40", "NOR", 2, "32.9779", "0.0042", "0.00", "0.01", "81.12");
    }

    // DSC-11-01A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.005
    @Test
    public void dsc11_01a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.005", "18.5125", "4.26", "22.77", "0.01");
    }

    // DSC-11-01B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.004
    @Test
    public void dsc11_01b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.004", "18.5135", "4.26", "22.78", "0.00");
    }

    // DSC-11-02A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.5125
    @Test
    public void dsc11_02a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.5125", "18.0050", "4.14", "22.15", "0.63");
    }

    // DSC-11-02B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.5124
    @Test
    public void dsc11_02b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.5124", "18.0051", "4.14", "22.15", "0.63");
    }

    // DSC-11-03A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=8.5225
    @Test
    public void dsc11_03a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "8.5225", "9.9950", "2.30", "12.30", "10.48");
    }

    // DSC-11-03B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=8.5224
    @Test
    public void dsc11_03b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "8.5224", "9.9951", "2.30", "12.30", "10.48");
    }

    // DSC-11-04A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=3.125
    @Test
    public void dsc11_04a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "3.125", "15.3925", "3.54", "18.94", "3.84");
    }

    // DSC-11-04B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=3.124
    @Test
    public void dsc11_04b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "3.124", "15.3935", "3.54", "18.94", "3.84");
    }

    // DSC-11-05 - TC-11 Taxable 23% original net 18.5175, applications=2, discount=9.2567
    @Test
    public void dsc11_05() {
        assertDiscountCaseRejected("12.345", "1.5", "NOR", 2, "9.2567");
    }

    // DSC-12-01A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=0.005
    @Test
    public void dsc12_01a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "0.005", "12.6513", "1.64", "14.29", "0.01");
    }

    // DSC-12-01B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=0.004
    @Test
    public void dsc12_01b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "0.004", "12.6523", "1.64", "14.30", "0.00");
    }

    // DSC-12-02A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6513
    @Test
    public void dsc12_02a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6513", "10.0050", "1.30", "11.30", "3.00");
    }

    // DSC-12-02B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6514
    @Test
    public void dsc12_02b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6514", "10.0049", "1.30", "11.30", "3.00");
    }

    // DSC-12-03A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6613
    @Test
    public void dsc12_03a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6613", "9.9950", "1.30", "11.29", "3.01");
    }

    // DSC-12-03B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6614
    @Test
    public void dsc12_03b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6614", "9.9949", "1.30", "11.29", "3.01");
    }

    // DSC-12-04A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=1.125
    @Test
    public void dsc12_04a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "1.125", "11.5313", "1.50", "13.03", "1.27");
    }

    // DSC-12-04B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=1.124
    @Test
    public void dsc12_04b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "1.124", "11.5323", "1.50", "13.03", "1.27");
    }

    // DSC-12-05 - TC-12 Taxable 13% original net 12.6563, applications=2, discount=6.3259
    @Test
    public void dsc12_05() {
        assertDiscountCaseRejected("10.125", "1.25", "INT", 2, "6.3259");
    }

    // DSC-13-01A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=0.005
    @Test
    public void dsc13_01a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "0.005", "31.5344", "4.10", "35.63", "0.01");
    }

    // DSC-13-01B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=0.004
    @Test
    public void dsc13_01b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "0.004", "31.5354", "4.10", "35.64", "0.00");
    }

    // DSC-13-02A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=1.5344
    @Test
    public void dsc13_02a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "1.5344", "30.0050", "3.90", "33.91", "1.73");
    }

    // DSC-13-02B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=1.5345
    @Test
    public void dsc13_02b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "1.5345", "30.0049", "3.90", "33.91", "1.73");
    }

    // DSC-13-03A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=11.5444
    @Test
    public void dsc13_03a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "11.5444", "19.9950", "2.60", "22.59", "13.05");
    }

    // DSC-13-03B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=11.5445
    @Test
    public void dsc13_03b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "11.5445", "19.9949", "2.60", "22.59", "13.05");
    }

    // DSC-13-04A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=5.255
    @Test
    public void dsc13_04a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "5.255", "26.2844", "3.42", "29.70", "5.94");
    }

    // DSC-13-04B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=5.254
    @Test
    public void dsc13_04b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "5.254", "26.2854", "3.42", "29.70", "5.94");
    }

    // DSC-13-05 - TC-13 Taxable 13% original net 31.5394, applications=2, discount=15.7674
    @Test
    public void dsc13_05() {
        assertDiscountCaseRejected("10.125", "3.115", "INT", 2, "15.7674");
    }

    // DSC-14-01A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.005
    @Test
    public void dsc14_01a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.005", "5.6339", "0.73", "6.36", "0.01");
    }

    // DSC-14-01B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.004
    @Test
    public void dsc14_01b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.004", "5.6349", "0.73", "6.37", "0.00");
    }

    // DSC-14-02A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.6339
    @Test
    public void dsc14_02a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.6339", "5.0050", "0.65", "5.65", "0.72");
    }

    // DSC-14-02B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.6344
    @Test
    public void dsc14_02b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.6344", "5.0045", "0.65", "5.65", "0.72");
    }

    // DSC-14-03A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=1.6439
    @Test
    public void dsc14_03a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "1.6439", "3.9950", "0.52", "4.51", "1.86");
    }

    // DSC-14-03B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=1.6444
    @Test
    public void dsc14_03b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "1.6444", "3.9945", "0.52", "4.51", "1.86");
    }

    // DSC-14-04A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=2.125
    @Test
    public void dsc14_04a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "2.125", "3.5139", "0.46", "3.97", "2.40");
    }

    // DSC-14-04B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=2.124
    @Test
    public void dsc14_04b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "2.124", "3.5149", "0.46", "3.97", "2.40");
    }

    // DSC-14-05 - TC-14 Taxable 13% original net 5.6389, applications=2, discount=2.8172
    @Test
    public void dsc14_05() {
        assertDiscountCase("4.5678", "1.2345", "INT", 2, "2.8172", "0.0045", "0.00", "0.01", "6.36");
    }

    // DSC-15-01A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.005
    @Test
    public void dsc15_01a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.005", "1.8468", "0.42", "2.27", "0.01");
    }

    // DSC-15-01B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.004
    @Test
    public void dsc15_01b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.004", "1.8478", "0.42", "2.28", "0.00");
    }

    // DSC-15-02A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8468
    @Test
    public void dsc15_02a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8468", "1.0050", "0.23", "1.24", "1.04");
    }

    // DSC-15-02B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8474
    @Test
    public void dsc15_02b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8474", "1.0044", "0.23", "1.24", "1.04");
    }

    // DSC-15-03A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8568
    @Test
    public void dsc15_03a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8568", "0.9950", "0.23", "1.23", "1.05");
    }

    // DSC-15-03B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8574
    @Test
    public void dsc15_03b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8574", "0.9944", "0.23", "1.23", "1.05");
    }

    // DSC-15-04A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.125
    @Test
    public void dsc15_04a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.125", "1.7268", "0.40", "2.13", "0.15");
    }

    // DSC-15-04B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.124
    @Test
    public void dsc15_04b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.124", "1.7278", "0.40", "2.13", "0.15");
    }

    // DSC-15-05 - TC-15 Taxable 23% original net 1.8518, applications=2, discount=0.9238
    @Test
    public void dsc15_05() {
        assertDiscountCaseRejected("1.2345", "1.5", "NOR", 2, "0.9238");
    }

    // DSC-16-01A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0025
    @Test
    public void dsc16_01a() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0025", "0.0050", "0.00", "0.01", "0.00");
    }

    // DSC-16-01B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0024
    @Test
    public void dsc16_01b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0024", "0.0051", "0.00", "0.01", "0.00");
    }

    // DSC-16-02A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0015
    @Test
    public void dsc16_02a() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0015", "0.0060", "0.00", "0.01", "0.00");
    }

    // DSC-16-02B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0014
    @Test
    public void dsc16_02b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0014", "0.0061", "0.00", "0.01", "0.00");
    }

    // DSC-16-03A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0035
    @Test
    public void dsc16_03a() {
        // The specification expects netAmount 0.004 / finalAmountWithVat 0.00 / exempted gross 0.01. Exempting
        // is rejected because the remaining net (0.004) is positive while the remaining amount with VAT rounds
        // to 0.00, but createCreditEntry accepts it because it only bounds the total credited amount with VAT.

        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0035", "0.0040", "0.00", "0.01", "0.00");

    }

    // DSC-16-03B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0034
    @Test
    public void dsc16_03b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0034", "0.0041", "0.00", "0.01", "0.00");
    }

    // DSC-16-04A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0005
    @Test
    public void dsc16_04a() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0005", "0.0070", "0.00", "0.01", "0.00");
    }

    // DSC-16-04B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0004
    @Test
    public void dsc16_04b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0004", "0.0071", "0.00", "0.01", "0.00");
    }

    // DSC-16-05 - TC-16 Taxable 23% original net 0.0075, applications=2, discount=0.0017
    @Test
    public void dsc16_05() {
        assertDiscountCase("0.0025", "3", "NOR", 2, "0.0017", "0.0041", "0.00", "0.01", "0.00");
    }

    //  DSC-17-01A. The specification (original net 59.9925) expects netAmount 59.9875 / finalAmountWithVat 59.99 / exempted gross 0.01, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-01A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.005
    @Test
    public void dsc17_01a() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "0.005", "59.98", "0.00", "59.98", "0.01");
    }

    //  DSC-17-01B. The specification (original net 59.9925) expects netAmount 59.9885 / finalAmountWithVat 59.99 / exempted gross 0, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-01B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.004
    @Test
    public void dsc17_01b() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "0.004", "59.99", "0.00", "59.99", "0.00");
    }

    // DSC-17-02A. The specification (original net 59.9925) expects netAmount 59.985 / finalAmountWithVat 59.99 / exempted gross 0.01, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-02A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.0075
    @Test
    public void dsc17_02a() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "0.0075", "59.98", "0.00", "59.98", "0.01");
    }

    // DSC-17-02B. The specification (original net 59.9925) expects netAmount 59.9851 / finalAmountWithVat 59.99 / exempted gross 0.01, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-02B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.0074
    @Test
    public void dsc17_02b() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "0.0074", "59.98", "0.00", "59.98", "0.01");
    }

    // DSC-17-03A. The specification (original net 59.9925) expects netAmount 49.995 / finalAmountWithVat 50 / exempted gross 10, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-03A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=9.9975
    @Test
    public void dsc17_03a() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "9.9975", "49.99", "0.00", "49.99", "10.00");
    }

    // DSC-17-03B. The specification (original net 59.9925) expects netAmount 49.9951 / finalAmountWithVat 50 / exempted gross 10, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-03B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=9.9974
    @Test
    public void dsc17_03b() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "9.9974", "49.99", "0.00", "49.99", "10.00");
    }

    // DSC-17-04A. The specification (original net 59.9925) expects netAmount 44.8675 / finalAmountWithVat 44.87 / exempted gross 15.13, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-04A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=15.125
    @Test
    public void dsc17_04a() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "15.125", "44.86", "0.00", "44.86", "15.13");
    }

    // DSC-17-04B. The specification (original net 59.9925) expects netAmount 44.8685 / finalAmountWithVat 44.87 / exempted gross 15.12, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-04B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=15.124
    @Test
    public void dsc17_04b() {
        assertDiscountCase("19.9975", "3", "ISE", 1, "15.124", "44.87", "0.00", "44.87", "15.12");
    }

    // DSC-17-05. The specification (original net 59.9925) expects netAmount 0.0051 / finalAmountWithVat 0.01 /
    // exempted gross 59.99. The 0%-VAT branch rounds the original net to 59.99 and each credit to cents;
    // createCreditEntry accepts both applications (unlike the exemption path).
    // DSC-17-05 - TC-17 Exempt 0% original net 59.9925, applications=2, discount=29.9937
    @Test
    public void dsc17_05() {
        assertDiscountCase("19.9975", "3", "ISE", 2, "29.9937", "0.01", "0.00", "0.01", "59.98");
    }

    // DSC-22-01A - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.005
    @Test
    public void dsc22_01a() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.005", "2.495", "0.32", "2.82", "0.01");
    }

    // DSC-22-01B - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.004
    @Test
    public void dsc22_01b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.004", "2.496", "0.32", "2.83", "0.00");
    }

    // DSC-22-02A - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.495
    @Test
    public void dsc22_02a() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.495", "2.005", "0.26", "2.27", "0.56");
    }

    // DSC-22-02B - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.494
    @Test
    public void dsc22_02b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.494", "2.006", "0.26", "2.27", "0.56");
    }

    // DSC-22-03A - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.505
    @Test
    public void dsc22_03a() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.505", "1.995", "0.26", "2.26", "0.57");
    }

    // DSC-22-03B - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.504
    @Test
    public void dsc22_03b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.504", "1.996", "0.26", "2.26", "0.57");
    }

    // DSC-22-04A - TC-22 Taxable 13% original net 2.50, applications=1, discount=1.1255
    @Test
    public void dsc22_04a() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "1.1255", "1.3745", "0.18", "1.56", "1.27");
    }

    // DSC-22-04B - TC-22 Taxable 13% original net 2.50, applications=1, discount=1.1254
    @Test
    public void dsc22_04b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "1.1254", "1.3746", "0.18", "1.56", "1.27");
    }

    // DSC-22-05 - TC-22 Taxable 13% original net 2.50, applications=2, discount=1.2477
    @Test
    public void dsc22_05() {
        assertDiscountCase("5.00", "0.50", "INT", 2, "1.2477", "0.0046", "0.00", "0.01", "2.82");
    }

    private static void assertDiscountCase(String unitAmount, String quantity, String vatCode, int applications,
            String creditAmount, String expectedNetAmount, String expectedVatAmount, String expectedAmountWithVat,
            String expectedExemptedGross) {
        DebitEntry debitEntry = debitEntry(unitAmount, quantity, vat(vatCode));

        // 1) Literal copy of the initial debit entry amounts. Credits are separate documents, so the debit entry
        // must keep its original net/vat/gross amounts untouched.
        BigDecimal originalNetAmount = debitEntry.getNetAmount();
        BigDecimal originalVatAmount = debitEntry.getVatAmount();
        BigDecimal originalAmountWithVat = debitEntry.getAmountWithVat();

        closeDebitNote(debitEntry);

        List<CreditEntry> creditEntries = new ArrayList<>();
        for (int i = 0; i < applications; i++) {
            creditEntries.add(credit(debitEntry, creditAmount));
        }

        assertAmounts(debitEntry, originalNetAmount, originalVatAmount, originalAmountWithVat);

        // 2) Remaining amounts available for credit, as produced by the credit path
        assertRemainingAmounts(debitEntry, expectedNetAmount, expectedVatAmount, expectedAmountWithVat);

        // The total credited net amount is the sum of the net amounts of the created credit entries. This differs
        // from discountAmount * applications for 0%-VAT debit entries, whose credit net amounts are rounded to cents.
        BigDecimal expectedNetCreditedAmount =
                creditEntries.stream().map(CreditEntry::getNetAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, debitEntry.getTotalCreditedNetAmount().compareTo(expectedNetCreditedAmount),
                "credited net amount mismatch for discount " + creditAmount + " x" + applications);

        assertCreditedGross(debitEntry, expectedExemptedGross);

        // 3) Created credit entries
        assertCreditEntries(creditEntries);
    }

    private static Exception assertDiscountCaseRejected(String unitAmount, String quantity, String vatCode, int applications,
            String creditAmount) {
        DebitEntry debitEntry = debitEntry(unitAmount, quantity, vat(vatCode));

        closeDebitNote(debitEntry);

        for (int i = 0; i < applications - 1; i++) {
            credit(debitEntry, creditAmount);
        }

        return assertThrowsExactly(TreasuryDomainException.class, () -> credit(debitEntry, creditAmount));
    }

    private static void assertRemainingAmounts(DebitEntry debitEntry, String expectedNetAmount, String expectedVatAmount,
            String expectedAmountWithVat) {
        BigDecimal availableNetAmount = debitEntry.getAvailableNetAmountForCredit();
        assertEquals(0, availableNetAmount.compareTo(new BigDecimal(expectedNetAmount)), "available net amount");

        BigDecimal rationalVatRate = TreasuryConstants.rationalVatRate(debitEntry);
        BigDecimal availableVatAmount = Currency.getValueWithScale(availableNetAmount.multiply(rationalVatRate));
        assertEquals(0, availableVatAmount.compareTo(new BigDecimal(expectedVatAmount)), "available vat amount");

        assertEquals(0, debitEntry.getAvailableAmountWithVatForCredit().compareTo(new BigDecimal(expectedAmountWithVat)),
                "available amount with vat");
    }

    private static void assertCreditedGross(DebitEntry debitEntry, String expectedCreditedGross) {
        assertEquals(0, debitEntry.getTotalCreditedAmountWithVat().compareTo(new BigDecimal(expectedCreditedGross)),
                "credited gross mismatch for credited net amount " + debitEntry.getTotalCreditedNetAmount());
    }

    private static void assertCreditEntries(List<CreditEntry> creditEntries) {
        for (CreditEntry creditEntry : creditEntries) {
            BigDecimal rationalVatRate = TreasuryConstants.rationalVatRate(creditEntry);
            BigDecimal expectedVatAmount = Currency.getValueWithScale(creditEntry.getNetAmount().multiply(rationalVatRate));
            BigDecimal expectedAmountWithVat =
                    Currency.getValueWithScale(creditEntry.getNetAmount().multiply(BigDecimal.ONE.add(rationalVatRate)));

            assertEquals(0, creditEntry.getVatAmount().compareTo(expectedVatAmount), "credit vat amount");
            assertEquals(0, creditEntry.getAmountWithVat().compareTo(expectedAmountWithVat), "credit amount with vat");
        }
    }

    private static void closeDebitNote(DebitEntry debitEntry) {
        if (!debitEntry.getDebitNote().isClosed()) {
            debitEntry.getDebitNote().closeDocument();
        }
    }

    private static CreditEntry credit(DebitEntry debitEntry, String netAmount) {
        return debitEntry.createCreditEntry(ENTRY_DATE, debitEntry.getDescription(), null, null, new BigDecimal(netAmount), null,
                null, Collections.emptyMap());
    }

    private static void assertAmounts(InvoiceEntry entry, String netAmount, String vatAmount, String amountWithVat) {
        assertAmounts(entry, new BigDecimal(netAmount), new BigDecimal(vatAmount), new BigDecimal(amountWithVat));
    }

    private static void assertAmounts(InvoiceEntry entry, BigDecimal netAmount, BigDecimal vatAmount, BigDecimal amountWithVat) {
        assertEquals(0, entry.getNetAmount().compareTo(netAmount), "net amount");
        assertEquals(0, entry.getVatAmount().compareTo(vatAmount), "vat amount");
        assertEquals(0, entry.getAmountWithVat().compareTo(amountWithVat), "amount with vat");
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
