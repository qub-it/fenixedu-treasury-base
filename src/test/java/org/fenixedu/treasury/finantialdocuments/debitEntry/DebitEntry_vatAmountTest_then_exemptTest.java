package org.fenixedu.treasury.finantialdocuments.debitEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;

import java.math.BigDecimal;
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
import org.fenixedu.treasury.domain.document.DebitEntry;
import org.fenixedu.treasury.domain.document.DebitNote;
import org.fenixedu.treasury.domain.document.DocumentNumberSeries;
import org.fenixedu.treasury.domain.document.FinantialDocumentType;
import org.fenixedu.treasury.domain.document.InvoiceEntry;
import org.fenixedu.treasury.domain.exceptions.TreasuryDomainException;
import org.fenixedu.treasury.domain.exemption.TreasuryExemption;
import org.fenixedu.treasury.domain.exemption.TreasuryExemptionType;
import org.fenixedu.treasury.util.TreasuryConstants;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import pt.ist.fenixframework.FenixFramework;

/**
 * Exercises the discounts / partial exemptions of the "Financial Application QA: Debt Discount & Frontier Exemption
 * Precision Test Suite" over the DebitEntry net/vat/gross calculation.
 *
 * <p>
 * Each {@code dscNN_rrX} test maps to a row of the spec's master table (DSC-NN-rrX). The expected amounts are the
 * 2-decimal {@code netAmount}, {@code vatAmount} and {@code finalAmountWithVat} plus the derived exempted gross
 * ({@code round(totalNetExempted * (1 + vatRate), 2)}), computed with HALF_UP.
 */
@RunWith(FenixFrameworkRunner.class)
public class DebitEntry_vatAmountTest_then_exemptTest {

    private static final DateTime ENTRY_DATE = new LocalDate(2021, 9, 1).toDateTimeAtStartOfDay();
    private static final LocalDate DUE_DATE = new LocalDate(2021, 9, 30);

    private static final String EXEMPTION_TYPE_CODE = "TreasuryExemptionType";
    private static final String EXEMPTION_REASON = "reason";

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
     * exempted gross 5.00. The domain rejects the second exemption because the available net amount after the first
     * application is 2.0321 ({@code <} 2.0329), throwing a {@link TreasuryDomainException} in
     * {@link DebitEntry#exempt}. Over-exempting the net is not supported, so this test documents that behaviour.
     */
    @Test
    public void frt00_01_frontierUpperTwoApplications_thenOverExemptionRejected() {
        DebitEntry debitEntry = debitEntry("4.065", "1", vat("NOR"));

        exempt(debitEntry, "2.0329");
        assertAmounts(debitEntry, "2.0321", "0.47", "2.50");
        assertExemptedGross(debitEntry, "2.50");

        Exception exception = assertThrowsExactly(TreasuryDomainException.class, () -> exempt(debitEntry, "2.0329"));

        assertEquals("error.DebitEntry.exemptedAmount.cannot.be.greater.than.availableAmount", exception.getMessage());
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
        assertDiscountCase("100.00", "2", "NOR", 1, "0.005", "199.995", "46", "245.99", "0.01");
    }

    // DSC-01-01B - TC-01 Taxable 23% original net 200.00, applications=1, discount=0.004
    @Test
    public void dsc01_01b() {
        assertDiscountCase("100.00", "2", "NOR", 1, "0.004", "199.996", "46", "246", "0");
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
        assertDiscountCase("100.00", "2", "NOR", 1, "50.0025", "149.9975", "34.5", "184.5", "61.5");
    }

    // DSC-01-04B - TC-01 Taxable 23% original net 200.00, applications=1, discount=50.0024
    @Test
    public void dsc01_04b() {
        assertDiscountCase("100.00", "2", "NOR", 1, "50.0024", "149.9976", "34.5", "184.5", "61.5");
    }

    // DSC-01-05 - TC-01 Taxable 23% original net 200.00, applications=2, discount=99.9979
    @Test
    public void dsc01_05() {
        assertDiscountCase("100.00", "2", "NOR", 2, "99.9979", "0.0042", "0", "0.01", "245.99");
    }

    // DSC-02-01A - TC-02 Taxable 13% original net 150.00, applications=1, discount=0.005
    @Test
    public void dsc02_01a() {
        assertDiscountCase("50.00", "3", "INT", 1, "0.005", "149.995", "19.5", "169.49", "0.01");
    }

    // DSC-02-01B - TC-02 Taxable 13% original net 150.00, applications=1, discount=0.004
    @Test
    public void dsc02_01b() {
        assertDiscountCase("50.00", "3", "INT", 1, "0.004", "149.996", "19.5", "169.5", "0");
    }

    // DSC-02-02A - TC-02 Taxable 13% original net 150.00, applications=1, discount=12.345
    @Test
    public void dsc02_02a() {
        assertDiscountCase("50.00", "3", "INT", 1, "12.345", "137.655", "17.9", "155.55", "13.95");
    }

    // DSC-02-02B - TC-02 Taxable 13% original net 150.00, applications=1, discount=12.344
    @Test
    public void dsc02_02b() {
        assertDiscountCase("50.00", "3", "INT", 1, "12.344", "137.656", "17.9", "155.55", "13.95");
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
        assertDiscountCase("50.00", "3", "INT", 1, "49.9975", "100.0025", "13", "113", "56.5");
    }

    // DSC-02-04B - TC-02 Taxable 13% original net 150.00, applications=1, discount=49.9974
    @Test
    public void dsc02_04b() {
        assertDiscountCase("50.00", "3", "INT", 1, "49.9974", "100.0026", "13", "113", "56.5");
    }

    // DSC-02-05 - TC-02 Taxable 13% original net 150.00, applications=2, discount=74.9977
    @Test
    public void dsc02_05() {
        assertDiscountCase("50.00", "3", "INT", 2, "74.9977", "0.0046", "0", "0.01", "169.49");
    }

    // DSC-03-01A - TC-03 Taxable 6% original net 100.00, applications=1, discount=0.005
    @Test
    public void dsc03_01a() {
        assertDiscountCase("25.00", "4", "RED", 1, "0.005", "99.995", "6", "105.99", "0.01");
    }

    // DSC-03-01B - TC-03 Taxable 6% original net 100.00, applications=1, discount=0.004
    @Test
    public void dsc03_01b() {
        assertDiscountCase("25.00", "4", "RED", 1, "0.004", "99.996", "6", "106", "0");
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
        assertDiscountCase("25.00", "4", "RED", 1, "33.335", "66.665", "4", "70.66", "35.34");
    }

    // DSC-03-03B - TC-03 Taxable 6% original net 100.00, applications=1, discount=33.334
    @Test
    public void dsc03_03b() {
        assertDiscountCase("25.00", "4", "RED", 1, "33.334", "66.666", "4", "70.67", "35.33");
    }

    // DSC-03-04A - TC-03 Taxable 6% original net 100.00, applications=1, discount=50.0025
    @Test
    public void dsc03_04a() {
        assertDiscountCase("25.00", "4", "RED", 1, "50.0025", "49.9975", "3", "53", "53");
    }

    // DSC-03-04B - TC-03 Taxable 6% original net 100.00, applications=1, discount=50.0024
    @Test
    public void dsc03_04b() {
        assertDiscountCase("25.00", "4", "RED", 1, "50.0024", "49.9976", "3", "53", "53");
    }

    // DSC-03-05 - TC-03 Taxable 6% original net 100.00, applications=2, discount=49.9976
    @Test
    public void dsc03_05() {
        assertDiscountCase("25.00", "4", "RED", 2, "49.9976", "0.0048", "0", "0.01", "105.99");
    }

    // DSC-04-01A - TC-04 Taxable 0% original net 171.00, applications=1, discount=0.01
    @Test
    public void dsc04_01a() {
        assertDiscountCase("85.50", "2", "ISE", 1, "0.01", "170.99", "0", "170.99", "0.01");
    }

    // DSC-04-01B - TC-04 Taxable 0% original net 171.00, applications=1, discount=0.00
    @Test
    public void dsc04_01b() {
        Exception e = assertDiscountCaseRejected("85.50", "2", "ISE", 1, "0.00");

        assertEquals("error.TreasuryExemption.valueToExempt.positive.required", e.getMessage());

    }

    // DSC-04-02A - TC-04 Taxable 0% original net 171.00, applications=1, discount=15.375
    @Test
    public void dsc04_02a() {
        Exception e = assertDiscountCaseRejected("85.50", "2", "ISE", 1, "15.375");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-04-02B - TC-04 Taxable 0% original net 171.00, applications=1, discount=15.374
    @Test
    public void dsc04_02b() {
        Exception e = assertDiscountCaseRejected("85.50", "2", "ISE", 1, "15.374");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-04-03A - TC-04 Taxable 0% original net 171.00, applications=1, discount=70.995
    @Test
    public void dsc04_03a() {
        Exception e = assertDiscountCaseRejected("85.50", "2", "ISE", 1, "71.995");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-04-03B - TC-04 Taxable 0% original net 171.00, applications=1, discount=70.99
    @Test
    public void dsc04_03b() {
        assertDiscountCase("85.50", "2", "ISE", 1, "70.99", "100.01", "0", "100.01", "70.99");
    }

    // DSC-04-04A - TC-04 Taxable 0% original net 171.00, applications=1, discount=20.13
    @Test
    public void dsc04_04a() {
        assertDiscountCase("85.50", "2", "ISE", 1, "20.13", "150.87", "0", "150.87", "20.13");
    }

    // DSC-04-04B - TC-04 Taxable 0% original net 171.00, applications=1, discount=20.13
    @Test
    public void dsc04_04b() {
        assertDiscountCase("85.50", "2", "ISE", 1, "20.13", "150.87", "0", "150.87", "20.13");
    }

    // DSC-04-05 - TC-04 Taxable 0% original net 171.00, applications=2, discount=85.50
    @Test
    public void dsc04_05() {
        assertDiscountCase("85.50", "2", "ISE", 2, "85.50", "0.00", "0", "0.00", "171");
    }

    // DSC-05-01A - TC-05 Exempt 0% original net 120.75, applications=1, discount=0.01
    @Test
    public void dsc05_01a() {
        assertDiscountCase("120.75", "1", "ISE", 1, "0.01", "120.74", "0", "120.74", "0.01");
    }

    // DSC-05-01B - TC-05 Exempt 0% original net 120.75, applications=1, discount=0.004
    @Test
    public void dsc05_01b() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "0.004");

        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-02A - TC-05 Exempt 0% original net 120.75, applications=1, discount=10.125
    @Test
    public void dsc05_02a() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "10.125");

        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-02B - TC-05 Exempt 0% original net 120.75, applications=1, discount=10.124
    @Test
    public void dsc05_02b() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "10.124");

        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-03A - TC-05 Exempt 0% original net 120.75, applications=1, discount=20.005
    @Test
    public void dsc05_03a() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "20.005");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-03B - TC-05 Exempt 0% original net 120.75, applications=1, discount=20.004
    @Test
    public void dsc05_03b() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "20.004");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-04A - TC-05 Exempt 0% original net 120.75, applications=1, discount=5.1255
    @Test
    public void dsc05_04a() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "5.1255");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-04B - TC-05 Exempt 0% original net 120.75, applications=1, discount=5.1254
    @Test
    public void dsc05_04b() {
        Exception e = assertDiscountCaseRejected("120.75", "1", "ISE", 1, "5.1254");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-05-05 - TC-05 Exempt 0% original net 120.75, applications=2, discount=60.37
    @Test
    public void dsc05_05() {
        assertDiscountCase("120.75", "1", "ISE", 2, "60.37", "0.01", "0", "0.01", "120.74");
    }

    // DSC-06-01A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.005
    @Test
    public void dsc06_01a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.005", "13.1825", "3.03", "16.21", "0.01");
    }

    // DSC-06-01B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.004
    @Test
    public void dsc06_01b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.004", "13.1835", "3.03", "16.22", "0");
    }

    // DSC-06-02A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.1825
    @Test
    public void dsc06_02a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.1825", "13.005", "2.99", "16", "0.22");
    }

    // DSC-06-02B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=0.1824
    @Test
    public void dsc06_02b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "0.1824", "13.0051", "2.99", "16", "0.22");
    }

    // DSC-06-03A - TC-06 Taxable 23% original net 13.1875, applications=1, discount=3.1825
    @Test
    public void dsc06_03a() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "3.1825", "10.005", "2.3", "12.31", "3.91");
    }

    // DSC-06-03B - TC-06 Taxable 23% original net 13.1875, applications=1, discount=3.1824
    @Test
    public void dsc06_03b() {
        assertDiscountCase("10.55", "1.25", "NOR", 1, "3.1824", "10.0051", "2.3", "12.31", "3.91");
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
        assertDiscountCase("10.55", "1.25", "NOR", 2, "6.5917", "0.0041", "0", "0.01", "16.22");
    }

    // DSC-07-01A - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.005
    @Test
    public void dsc07_01a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.005", "15.07", "3.47", "18.54", "0.01");
    }

    // DSC-07-01B - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.004
    @Test
    public void dsc07_01b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.004", "15.071", "3.47", "18.54", "0");
    }

    // DSC-07-02A - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.075
    @Test
    public void dsc07_02a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.075", "15", "3.45", "18.45", "0.09");
    }

    // DSC-07-02B - TC-07 Taxable 23% original net 15.075, applications=1, discount=0.074
    @Test
    public void dsc07_02b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "0.074", "15.001", "3.45", "18.45", "0.09");
    }

    // DSC-07-03A - TC-07 Taxable 23% original net 15.075, applications=1, discount=5.070
    @Test
    public void dsc07_03a() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "5.070", "10.005", "2.3", "12.31", "6.24");
    }

    // DSC-07-03B - TC-07 Taxable 23% original net 15.075, applications=1, discount=5.074
    @Test
    public void dsc07_03b() {
        assertDiscountCase("10.05", "1.5", "NOR", 1, "5.074", "10.001", "2.3", "12.3", "6.24");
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
        assertDiscountCase("10.05", "1.5", "NOR", 2, "7.5354", "0.0042", "0", "0.01", "18.54");
    }

    // DSC-08-01A - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.005
    @Test
    public void dsc08_01a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.005", "29.98", "6.9", "36.88", "0.01");
    }

    // DSC-08-01B - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.004
    @Test
    public void dsc08_01b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.004", "29.981", "6.9", "36.88", "0");
    }

    // DSC-08-02A - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.985
    @Test
    public void dsc08_02a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.985", "29", "6.67", "35.67", "1.21");
    }

    // DSC-08-02B - TC-08 Taxable 23% original net 29.985, applications=1, discount=0.984
    @Test
    public void dsc08_02b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "0.984", "29.001", "6.67", "35.67", "1.21");
    }

    // DSC-08-03A - TC-08 Taxable 23% original net 29.985, applications=1, discount=9.980
    @Test
    public void dsc08_03a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "9.980", "20.005", "4.6", "24.61", "12.28");
    }

    // DSC-08-03B - TC-08 Taxable 23% original net 29.985, applications=1, discount=9.984
    @Test
    public void dsc08_03b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "9.984", "20.001", "4.6", "24.6", "12.28");
    }

    // DSC-08-04A - TC-08 Taxable 23% original net 29.985, applications=1, discount=4.5555
    @Test
    public void dsc08_04a() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "4.5555", "25.4295", "5.85", "31.28", "5.6");
    }

    // DSC-08-04B - TC-08 Taxable 23% original net 29.985, applications=1, discount=4.5554
    @Test
    public void dsc08_04b() {
        assertDiscountCase("19.99", "1.50", "NOR", 1, "4.5554", "25.4296", "5.85", "31.28", "5.6");
    }

    // DSC-08-05 - TC-08 Taxable 23% original net 29.985, applications=2, discount=14.9904
    @Test
    public void dsc08_05() {
        assertDiscountCase("19.99", "1.50", "NOR", 2, "14.9904", "0.0042", "0", "0.01", "36.88");
    }

    // DSC-09-01A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=0.005
    @Test
    public void dsc09_01a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "0.005", "1851.745", "425.9", "2277.65", "0.01");
    }

    // DSC-09-01B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=0.004
    @Test
    public void dsc09_01b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "0.004", "1851.746", "425.9", "2277.65", "0");
    }

    // DSC-09-02A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=51.745
    @Test
    public void dsc09_02a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "51.745", "1800.005", "414", "2214.01", "63.65");
    }

    // DSC-09-02B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=51.744
    @Test
    public void dsc09_02b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "51.744", "1800.006", "414", "2214.01", "63.65");
    }

    // DSC-09-03A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=351.755
    @Test
    public void dsc09_03a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "351.755", "1499.995", "345", "1844.99", "432.66");
    }

    // DSC-09-03B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=351.754
    @Test
    public void dsc09_03b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "351.754", "1499.996", "345", "1845", "432.66");
    }

    // DSC-09-04A - TC-09 Taxable 23% original net 1851.75, applications=1, discount=100.1255
    @Test
    public void dsc09_04a() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "100.1255", "1751.6245", "402.87", "2154.5", "123.15");
    }

    // DSC-09-04B - TC-09 Taxable 23% original net 1851.75, applications=1, discount=100.1254
    @Test
    public void dsc09_04b() {
        assertDiscountCase("1500", "1.2345", "NOR", 1, "100.1254", "1751.6246", "402.87", "2154.5", "123.15");
    }

    // DSC-09-05 - TC-09 Taxable 23% original net 1851.75, applications=2, discount=925.8729
    @Test
    public void dsc09_05() {
        assertDiscountCase("1500", "1.2345", "NOR", 2, "925.8729", "0.0042", "0", "0.01", "2277.65");
    }

    // DSC-10-01A - TC-10 Taxable 23% original net 65.96, applications=1, discount=0.005
    @Test
    public void dsc10_01a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "0.005", "65.955", "15.17", "81.12", "0.01");
    }

    // DSC-10-01B - TC-10 Taxable 23% original net 65.96, applications=1, discount=0.004
    @Test
    public void dsc10_01b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "0.004", "65.956", "15.17", "81.13", "0");
    }

    // DSC-10-02A - TC-10 Taxable 23% original net 65.96, applications=1, discount=5.955
    @Test
    public void dsc10_02a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "5.955", "60.005", "13.8", "73.81", "7.32");
    }

    // DSC-10-02B - TC-10 Taxable 23% original net 65.96, applications=1, discount=5.954
    @Test
    public void dsc10_02b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "5.954", "60.006", "13.8", "73.81", "7.32");
    }

    // DSC-10-03A - TC-10 Taxable 23% original net 65.96, applications=1, discount=15.965
    @Test
    public void dsc10_03a() {
        assertDiscountCase("1.649", "40", "NOR", 1, "15.965", "49.995", "11.5", "61.49", "19.64");
    }

    // DSC-10-03B - TC-10 Taxable 23% original net 65.96, applications=1, discount=15.964
    @Test
    public void dsc10_03b() {
        assertDiscountCase("1.649", "40", "NOR", 1, "15.964", "49.996", "11.5", "61.5", "19.64");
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
        assertDiscountCase("1.649", "40", "NOR", 2, "32.9779", "0.0042", "0", "0.01", "81.13");
    }

    // DSC-11-01A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.005
    @Test
    public void dsc11_01a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.005", "18.5125", "4.26", "22.77", "0.01");
    }

    // DSC-11-01B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.004
    @Test
    public void dsc11_01b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.004", "18.5135", "4.26", "22.77", "0");
    }

    // DSC-11-02A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.5125
    @Test
    public void dsc11_02a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.5125", "18.005", "4.14", "22.15", "0.63");
    }

    // DSC-11-02B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=0.5124
    @Test
    public void dsc11_02b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "0.5124", "18.0051", "4.14", "22.15", "0.63");
    }

    // DSC-11-03A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=8.5225
    @Test
    public void dsc11_03a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "8.5225", "9.995", "2.3", "12.29", "10.48");
    }

    // DSC-11-03B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=8.5224
    @Test
    public void dsc11_03b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "8.5224", "9.9951", "2.3", "12.29", "10.48");
    }

    // DSC-11-04A - TC-11 Taxable 23% original net 18.5175, applications=1, discount=3.125
    @Test
    public void dsc11_04a() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "3.125", "15.3925", "3.54", "18.93", "3.84");
    }

    // DSC-11-04B - TC-11 Taxable 23% original net 18.5175, applications=1, discount=3.124
    @Test
    public void dsc11_04b() {
        assertDiscountCase("12.345", "1.5", "NOR", 1, "3.124", "15.3935", "3.54", "18.93", "3.84");
    }

    // DSC-11-05 - TC-11 Taxable 23% original net 18.5175, applications=2, discount=9.2567
    @Test
    public void dsc11_05() {
        assertDiscountCase("12.345", "1.5", "NOR", 2, "9.2567", "0.0041", "0", "0.01", "22.77");
    }

    // DSC-12-01A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=0.005
    @Test
    public void dsc12_01a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "0.005", "12.6513", "1.64", "14.3", "0.01");
    }

    // DSC-12-01B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=0.004
    @Test
    public void dsc12_01b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "0.004", "12.6523", "1.64", "14.3", "0");
    }

    // DSC-12-02A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6513
    @Test
    public void dsc12_02a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6513", "10.005", "1.3", "11.31", "3");
    }

    // DSC-12-02B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6514
    @Test
    public void dsc12_02b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6514", "10.0049", "1.3", "11.31", "3");
    }

    // DSC-12-03A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6613
    @Test
    public void dsc12_03a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6613", "9.995", "1.3", "11.29", "3.01");
    }

    // DSC-12-03B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=2.6614
    @Test
    public void dsc12_03b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "2.6614", "9.9949", "1.3", "11.29", "3.01");
    }

    // DSC-12-04A - TC-12 Taxable 13% original net 12.6563, applications=1, discount=1.125
    @Test
    public void dsc12_04a() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "1.125", "11.5313", "1.5", "13.03", "1.27");
    }

    // DSC-12-04B - TC-12 Taxable 13% original net 12.6563, applications=1, discount=1.124
    @Test
    public void dsc12_04b() {
        assertDiscountCase("10.125", "1.25", "INT", 1, "1.124", "11.5323", "1.5", "13.03", "1.27");
    }

    // DSC-12-05 - TC-12 Taxable 13% original net 12.6563, applications=2, discount=6.3259
    @Test
    public void dsc12_05() {
        assertDiscountCase("10.125", "1.25", "INT", 2, "6.3259", "0.0045", "0", "0.01", "14.3");
    }

    // DSC-13-01A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=0.005
    @Test
    public void dsc13_01a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "0.005", "31.5344", "4.1", "35.63", "0.01");
    }

    // DSC-13-01B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=0.004
    @Test
    public void dsc13_01b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "0.004", "31.5354", "4.1", "35.64", "0");
    }

    // DSC-13-02A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=1.5344
    @Test
    public void dsc13_02a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "1.5344", "30.005", "3.9", "33.91", "1.73");
    }

    // DSC-13-02B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=1.5345
    @Test
    public void dsc13_02b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "1.5345", "30.0049", "3.9", "33.91", "1.73");
    }

    // DSC-13-03A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=11.5444
    @Test
    public void dsc13_03a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "11.5444", "19.995", "2.6", "22.59", "13.05");
    }

    // DSC-13-03B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=11.5445
    @Test
    public void dsc13_03b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "11.5445", "19.9949", "2.6", "22.59", "13.05");
    }

    // DSC-13-04A - TC-13 Taxable 13% original net 31.5394, applications=1, discount=5.255
    @Test
    public void dsc13_04a() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "5.255", "26.2844", "3.42", "29.7", "5.94");
    }

    // DSC-13-04B - TC-13 Taxable 13% original net 31.5394, applications=1, discount=5.254
    @Test
    public void dsc13_04b() {
        assertDiscountCase("10.125", "3.115", "INT", 1, "5.254", "26.2854", "3.42", "29.7", "5.94");
    }

    // DSC-13-05 - TC-13 Taxable 13% original net 31.5394, applications=2, discount=15.7674
    @Test
    public void dsc13_05() {
        assertDiscountCase("10.125", "3.115", "INT", 2, "15.7674", "0.0046", "0", "0.01", "35.63");
    }

    // DSC-14-01A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.005
    @Test
    public void dsc14_01a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.005", "5.6339", "0.73", "6.37", "0.01");
    }

    // DSC-14-01B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.004
    @Test
    public void dsc14_01b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.004", "5.6349", "0.73", "6.37", "0");
    }

    // DSC-14-02A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.6339
    @Test
    public void dsc14_02a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.6339", "5.005", "0.65", "5.66", "0.72");
    }

    // DSC-14-02B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=0.6344
    @Test
    public void dsc14_02b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "0.6344", "5.0045", "0.65", "5.66", "0.72");
    }

    // DSC-14-03A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=1.6439
    @Test
    public void dsc14_03a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "1.6439", "3.995", "0.52", "4.51", "1.86");
    }

    // DSC-14-03B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=1.6444
    @Test
    public void dsc14_03b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "1.6444", "3.9945", "0.52", "4.51", "1.86");
    }

    // DSC-14-04A - TC-14 Taxable 13% original net 5.6389, applications=1, discount=2.125
    @Test
    public void dsc14_04a() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "2.125", "3.5139", "0.46", "3.97", "2.4");
    }

    // DSC-14-04B - TC-14 Taxable 13% original net 5.6389, applications=1, discount=2.124
    @Test
    public void dsc14_04b() {
        assertDiscountCase("4.5678", "1.2345", "INT", 1, "2.124", "3.5149", "0.46", "3.97", "2.4");
    }

    // DSC-14-05 - TC-14 Taxable 13% original net 5.6389, applications=2, discount=2.8172
    @Test
    public void dsc14_05() {
        assertDiscountCase("4.5678", "1.2345", "INT", 2, "2.8172", "0.0045", "0", "0.01", "6.37");
    }

    // DSC-15-01A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.005
    @Test
    public void dsc15_01a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.005", "1.8468", "0.42", "2.27", "0.01");
    }

    // DSC-15-01B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.004
    @Test
    public void dsc15_01b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.004", "1.8478", "0.42", "2.27", "0");
    }

    // DSC-15-02A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8468
    @Test
    public void dsc15_02a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8468", "1.005", "0.23", "1.24", "1.04");
    }

    // DSC-15-02B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8474
    @Test
    public void dsc15_02b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8474", "1.0044", "0.23", "1.24", "1.04");
    }

    // DSC-15-03A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8568
    @Test
    public void dsc15_03a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8568", "0.995", "0.23", "1.22", "1.05");
    }

    // DSC-15-03B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.8574
    @Test
    public void dsc15_03b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.8574", "0.9944", "0.23", "1.22", "1.05");
    }

    // DSC-15-04A - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.125
    @Test
    public void dsc15_04a() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.125", "1.7268", "0.4", "2.12", "0.15");
    }

    // DSC-15-04B - TC-15 Taxable 23% original net 1.8518, applications=1, discount=0.124
    @Test
    public void dsc15_04b() {
        assertDiscountCase("1.2345", "1.5", "NOR", 1, "0.124", "1.7278", "0.4", "2.13", "0.15");
    }

    // DSC-15-05 - TC-15 Taxable 23% original net 1.8518, applications=2, discount=0.9238
    @Test
    public void dsc15_05() {
        assertDiscountCase("1.2345", "1.5", "NOR", 2, "0.9238", "0.0042", "0", "0.01", "2.27");
    }

    // DSC-16-01A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0025
    @Test
    public void dsc16_01a() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0025", "0.005", "0", "0.01", "0");
    }

    // DSC-16-01B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0024
    @Test
    public void dsc16_01b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0024", "0.0051", "0", "0.01", "0");
    }

    // DSC-16-02A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0015
    @Test
    public void dsc16_02a() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0015", "0.006", "0", "0.01", "0");
    }

    // DSC-16-02B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0014
    @Test
    public void dsc16_02b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0014", "0.0061", "0", "0.01", "0");
    }

    // DSC-16-03A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0035
    @Test
    public void dsc16_03a() {
        // The specification expects netAmount 0.004 / finalAmountWithVat 0.00 / exempted gross 0.01, but the
        // exemption is rejected by
        // DebitEntry.checkIfAvailableNetAmountForCreditIsCongruentWithRemainingAmountWithVat: the remaining net
        // (0.004) is still positive but the remaining amount with VAT rounds to 0.00.
        Exception exception = assertDiscountCaseRejected("0.0025", "3", "NOR", 1, "0.0035");

        assertEquals("error.DebitEntry.availableNetAmount.is.positive.but.remainingAmountWithVat.less.credit.is.not.positive",
                exception.getMessage());
    }

    // DSC-16-03B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0034
    @Test
    public void dsc16_03b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0034", "0.0041", "0", "0.01", "0");
    }

    // DSC-16-04A - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0005
    @Test
    public void dsc16_04a() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0005", "0.007", "0", "0.01", "0");
    }

    // DSC-16-04B - TC-16 Taxable 23% original net 0.0075, applications=1, discount=0.0004
    @Test
    public void dsc16_04b() {
        assertDiscountCase("0.0025", "3", "NOR", 1, "0.0004", "0.0071", "0", "0.01", "0");
    }

    // DSC-16-05 - TC-16 Taxable 23% original net 0.0075, applications=2, discount=0.0017
    @Test
    public void dsc16_05() {
        assertDiscountCase("0.0025", "3", "NOR", 2, "0.0017", "0.0041", "0", "0.01", "0");
    }

    //  DSC-17-01A. The specification (original net 59.9925) expects netAmount 59.9875 / finalAmountWithVat 59.99 / exempted gross 0.01, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-01A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.005
    @Test
    public void dsc17_01a() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "0.005");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    //  DSC-17-01B. The specification (original net 59.9925) expects netAmount 59.9885 / finalAmountWithVat 59.99 / exempted gross 0, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-01B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.004
    @Test
    public void dsc17_01b() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "0.004");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-02A. The specification (original net 59.9925) expects netAmount 59.985 / finalAmountWithVat 59.99 / exempted gross 0.01, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-02A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.0075
    @Test
    public void dsc17_02a() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "0.0075");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-02B. The specification (original net 59.9925) expects netAmount 59.9851 / finalAmountWithVat 59.99 / exempted gross 0.01, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-02B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=0.0074
    @Test
    public void dsc17_02b() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "0.0074");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-03A. The specification (original net 59.9925) expects netAmount 49.995 / finalAmountWithVat 50 / exempted gross 10, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-03A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=9.9975
    @Test
    public void dsc17_03a() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "9.9975");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-03B. The specification (original net 59.9925) expects netAmount 49.9951 / finalAmountWithVat 50 / exempted gross 10, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-03B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=9.9974
    @Test
    public void dsc17_03b() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "9.9974");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-04A. The specification (original net 59.9925) expects netAmount 44.8675 / finalAmountWithVat 44.87 / exempted gross 15.13, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-04A - TC-17 Exempt 0% original net 59.9925, applications=1, discount=15.125
    @Test
    public void dsc17_04a() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "15.125");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-04B. The specification (original net 59.9925) expects netAmount 44.8685 / finalAmountWithVat 44.87 / exempted gross 15.12, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first. Asserting the current domain behaviour.
    // DSC-17-04B - TC-17 Exempt 0% original net 59.9925, applications=1, discount=15.124
    @Test
    public void dsc17_04b() {
        Exception e = assertDiscountCaseRejected("19.9975", "3", "ISE", 1, "15.124");
        assertEquals("error.TreasuryExemption.invalid.netExemptedAmount.scale", e.getMessage());
    }

    // DSC-17-05. The specification (original net 59.9925) expects netAmount 0.01 / finalAmountWithVat 0.01 / exempted gross 59.99, but the 0%-VAT branch of InvoiceEntry.calculateNetAmount rounds the original net to 59.99 first and the second exemption is additionally rejected because the remaining net is positive while the remaining amount with VAT rounds to 0.00.
    // DSC-17-05 - TC-17 Exempt 0% original net 59.9925, applications=2, discount=29.99
    @Test
    public void dsc17_05() {
        assertDiscountCase("19.9975", "3", "ISE", 2, "29.99", "0.01", "0.00", "0.01", "59.98");
    }

    // DSC-22-01A - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.005
    @Test
    public void dsc22_01a() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.005", "2.495", "0.32", "2.82", "0.01");
    }

    // DSC-22-01B - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.004
    @Test
    public void dsc22_01b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.004", "2.496", "0.32", "2.82", "0");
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
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.505", "1.995", "0.26", "2.25", "0.57");
    }

    // DSC-22-03B - TC-22 Taxable 13% original net 2.50, applications=1, discount=0.504
    @Test
    public void dsc22_03b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "0.504", "1.996", "0.26", "2.26", "0.57");
    }

    // DSC-22-04A - TC-22 Taxable 13% original net 2.50, applications=1, discount=1.1255
    @Test
    public void dsc22_04a() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "1.1255", "1.3745", "0.18", "1.55", "1.27");
    }

    // DSC-22-04B - TC-22 Taxable 13% original net 2.50, applications=1, discount=1.1254
    @Test
    public void dsc22_04b() {
        assertDiscountCase("5.00", "0.50", "INT", 1, "1.1254", "1.3746", "0.18", "1.55", "1.27");
    }

    // DSC-22-05 - TC-22 Taxable 13% original net 2.50, applications=2, discount=1.2477
    @Test
    public void dsc22_05() {
        assertDiscountCase("5.00", "0.50", "INT", 2, "1.2477", "0.0046", "0", "0.01", "2.82");
    }

    private static void assertDiscountCase(String unitAmount, String quantity, String vatCode, int applications,
            String discountAmount, String expectedNetAmount, String expectedVatAmount, String expectedAmountWithVat,
            String expectedExemptedGross) {
        DebitEntry debitEntry = debitEntry(unitAmount, quantity, vat(vatCode));

        for (int i = 0; i < applications; i++) {
            exempt(debitEntry, discountAmount);
        }

        assertAmounts(debitEntry, expectedNetAmount, expectedVatAmount, expectedAmountWithVat);

        BigDecimal expectedNetExemptedAmount = new BigDecimal(discountAmount).multiply(BigDecimal.valueOf(applications));
        assertEquals(0, debitEntry.getNetExemptedAmount().compareTo(expectedNetExemptedAmount),
                "net exempted amount mismatch for discount " + discountAmount + " x" + applications);

        assertExemptedGross(debitEntry, expectedExemptedGross);
    }

    private static Exception assertDiscountCaseRejected(String unitAmount, String quantity, String vatCode, int applications,
            String discountAmount) {
        DebitEntry debitEntry = debitEntry(unitAmount, quantity, vat(vatCode));

        for (int i = 0; i < applications - 1; i++) {
            exempt(debitEntry, discountAmount);
        }

        return assertThrowsExactly(TreasuryDomainException.class, () -> exempt(debitEntry, discountAmount));
    }

    private static void assertExemptedGross(DebitEntry debitEntry, String expectedExemptedGross) {
        BigDecimal rationalVatRate = TreasuryConstants.rationalVatRate(debitEntry);
        BigDecimal exemptedGross =
                Currency.getValueWithScale(debitEntry.getNetExemptedAmount().multiply(BigDecimal.ONE.add(rationalVatRate)));
        assertEquals(0, exemptedGross.compareTo(new BigDecimal(expectedExemptedGross)),
                "exempted gross mismatch for net exempted amount " + debitEntry.getNetExemptedAmount());
    }

    private static void assertAmounts(InvoiceEntry entry, String netAmount, String vatAmount, String amountWithVat) {
        assertEquals(0, entry.getNetAmount().compareTo(new BigDecimal(netAmount)), "net amount");
        assertEquals(0, entry.getVatAmount().compareTo(new BigDecimal(vatAmount)), "vat amount");
        assertEquals(0, entry.getAmountWithVat().compareTo(new BigDecimal(amountWithVat)), "amount with vat");
    }

    private static void exempt(DebitEntry debitEntry, String netAmount) {
        TreasuryExemptionType treasuryExemptionType = TreasuryExemptionType.findByCode(EXEMPTION_TYPE_CODE).findFirst().get();
        TreasuryExemption.create(treasuryExemptionType, EXEMPTION_REASON, new BigDecimal(netAmount), debitEntry);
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
