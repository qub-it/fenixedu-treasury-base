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
import org.fenixedu.treasury.domain.exemption.TreasuryExemption;
import org.fenixedu.treasury.domain.exemption.TreasuryExemptionType;
import org.fenixedu.treasury.util.TreasuryConstants;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.runner.RunWith;

import pt.ist.fenixframework.FenixFramework;

@RunWith(FenixFrameworkRunner.class)
public class SplitDebitEntriesWithNormalVatAndExemptionsAppliedTest {

    private static final DateTime ENTRY_DATE = new LocalDate(2021, 9, 1).toDateTimeAtStartOfDay();
    private static final LocalDate DUE_DATE = new LocalDate(2021, 9, 30);
    private static final String UNIT_AMOUNT = "4.065";
    private static final String EXEMPTION_TYPE_CODE = "TreasuryExemptionType";
    private static final String EXEMPTION_REASON = "reason";
    private static final String EXEMPTION_NET_AMOUNT = "2.0329";
    private static final String ORIGINAL_NET_AMOUNT = "2.0321";
    private static final String ORIGINAL_VAT_AMOUNT = "0.47";
    private static final String ORIGINAL_AMOUNT_WITH_VAT = "2.50";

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

    @Test
    public void tc01_splitAlmostAllAmountWithExemption() {
        assertSplitAmounts("2.49", "4.0492", "2.0244", "0.47", "2.0248", "0.0162", "0.0081", "0.00", "0.0081", "0.01");
    }

    @Test
    public void tc02_splitAlmostThreeQuartersOfAmountWithExemption() {
        assertSplitAmounts("1.88", "3.0572", "1.5285", "0.35", "1.5287", "1.0083", "0.5041", "0.12", "0.5042", "0.62");
    }

    @Test
    public void tc03_splitHalfOfAmountWithExemption() {
        assertSplitAmounts("1.25", "2.0328", "1.0163", "0.23", "1.0165", "2.0327", "1.0163", "0.23", "1.0164", "1.25");
    }

    @Test
    public void tc04_splitIntermediateAmountWithExemption() {
        assertSplitAmounts("0.99", "1.6099", "0.8049", "0.19", "0.8050", "2.4555", "1.2276", "0.28", "1.2279", "1.51");
    }

    @Test
    public void tc05_splitSmallestAmountWithExemption() {
        assertSplitAmounts("0.01", "0.0162", "0.0081", "0.00", "0.0081", "4.0492", "2.0244", "0.47", "2.0248", "2.49");
    }

    private static void assertSplitAmounts(String splitAmountWithVat, String splitUnitAmount, String splitNetAmount,
            String splitVatAmount, String splitExemptionAmount, String remainingUnitAmount, String remainingNetAmount,
            String remainingVatAmount, String remainingExemptionAmount, String remainingAmountWithVat) {
        DebitEntry debitEntry = debitEntry(UNIT_AMOUNT, "1", vat("NOR"));
        exempt(debitEntry, EXEMPTION_NET_AMOUNT);
        assertAmounts(debitEntry, UNIT_AMOUNT, ORIGINAL_NET_AMOUNT, ORIGINAL_VAT_AMOUNT, ORIGINAL_AMOUNT_WITH_VAT);
        assertNetExemptedAmount(debitEntry, EXEMPTION_NET_AMOUNT);

        DebitEntry splittedDebitEntry = debitEntry.splitDebitEntry(new BigDecimal(splitAmountWithVat), "teste");

        assertEquals(1, debitEntry.getSplittedDebitEntriesSet().size());
        assertTrue(debitEntry.getSplittedDebitEntriesSet().contains(splittedDebitEntry));
        assertAmounts(splittedDebitEntry, splitUnitAmount, splitNetAmount, splitVatAmount, splitAmountWithVat);
        assertNetExemptedAmount(splittedDebitEntry, splitExemptionAmount);
        assertAmounts(debitEntry, remainingUnitAmount, remainingNetAmount, remainingVatAmount, remainingAmountWithVat);
        assertNetExemptedAmount(debitEntry, remainingExemptionAmount);
    }

    private static void assertAmounts(InvoiceEntry entry, String unitAmount, String netAmount, String vatAmount,
            String amountWithVat) {
        assertEquals(0, entry.getAmount().compareTo(new BigDecimal(unitAmount)));
        assertEquals(0, entry.getNetAmount().compareTo(new BigDecimal(netAmount)));
        assertEquals(0, entry.getVatAmount().compareTo(new BigDecimal(vatAmount)));
        assertEquals(0, entry.getAmountWithVat().compareTo(new BigDecimal(amountWithVat)));
    }

    private static void assertNetExemptedAmount(InvoiceEntry entry, String netExemptedAmount) {
        assertEquals(0, entry.getNetExemptedAmount().compareTo(new BigDecimal(netExemptedAmount)));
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
