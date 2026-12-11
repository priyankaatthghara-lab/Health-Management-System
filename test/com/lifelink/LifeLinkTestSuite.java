package com.lifelink;

import com.lifelink.dao.DatabaseManager;
import com.lifelink.exception.BloodBankException;
import com.lifelink.exception.IneligibleDonorException;
import com.lifelink.exception.InsufficientStockException;
import com.lifelink.model.BloodGroup;
import com.lifelink.model.BloodRequest;
import com.lifelink.model.BloodUnit;
import com.lifelink.model.Donor;
import com.lifelink.model.PatientRecipient;
import com.lifelink.model.Person;
import com.lifelink.service.BloodBankService;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Standalone automated test suite for LifeLink (zero external test framework required).
 * Covers OOP polymorphism, ABO/Rh compatibility, donor eligibility exceptions,
 * PriorityQueue triage, JDBC transactions, and expiry auditing.
 */
public class LifeLinkTestSuite {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("=== LifeLink Automated Test Suite ===");
        runTest("testPolymorphismAndInheritance", LifeLinkTestSuite::testPolymorphismAndInheritance);
        runTest("testAboRhCompatibilityMatrix", LifeLinkTestSuite::testAboRhCompatibilityMatrix);
        runTest("testDonorEligibilityValidation", LifeLinkTestSuite::testDonorEligibilityValidation);
        runTest("testJdbcSeedAndGenerics", LifeLinkTestSuite::testJdbcSeedAndGenerics);
        runTest("testPriorityQueueAndTransactionalFulfillment", LifeLinkTestSuite::testPriorityQueueAndTransactionalFulfillment);
        runTest("testInsufficientStockRollback", LifeLinkTestSuite::testInsufficientStockRollback);
        runTest("testExpiryAuditSweep", LifeLinkTestSuite::testExpiryAuditSweep);

        System.out.printf("%nResults: %d passed, %d failed%n", passed, failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    @FunctionalInterface
    interface TestCase {
        void run() throws Exception;
    }

    private static void runTest(String name, TestCase tc) {
        try {
            tc.run();
            passed++;
            System.out.println("[PASS] " + name);
        } catch (Throwable t) {
            failed++;
            System.err.println("[FAIL] " + name + " -> " + t.getMessage());
            t.printStackTrace(System.err);
        }
    }

    private static BloodBankService createFreshService(String dbName) throws BloodBankException {
        DatabaseManager db = new DatabaseManager("jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1", "sa", "");
        db.initializeSchemaAndSeed();
        return new BloodBankService(db);
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void testPolymorphismAndInheritance() {
        Person donor = new Donor(1, "Aarav", 26, "9999999999", "Delhi", BloodGroup.O_NEG, 70.0, null, 2, true);
        Person recipient = new PatientRecipient(2, "Meera", 34, "8888888888", "Noida", BloodGroup.AB_POS, "Apollo", "ICU-2");

        assertTrue(donor.getRoleSummary().contains("Blood Donor"), "Donor role summary mismatch");
        assertTrue(recipient.getRoleSummary().contains("Recipient"), "Recipient role summary mismatch");
        assertTrue(donor.getProfileDetails().contains("O-"), "Profile details should include blood group");
    }

    private static void testAboRhCompatibilityMatrix() {
        Set<BloodGroup> oNegReceivers = BloodGroup.O_NEG.getCompatibleDonorGroups();
        assertEquals(1, oNegReceivers.size(), "O- can only receive from O-");
        assertTrue(oNegReceivers.contains(BloodGroup.O_NEG), "O- must accept O-");

        Set<BloodGroup> abPosReceivers = BloodGroup.AB_POS.getCompatibleDonorGroups();
        assertEquals(8, abPosReceivers.size(), "AB+ is universal recipient and must accept all 8 groups");
        assertTrue(BloodGroup.O_NEG.canDonateTo(BloodGroup.A_POS), "O- must be able to donate to A+");
    }

    private static void testDonorEligibilityValidation() {
        Donor underage = new Donor(1, "Minor", 17, "999", "Delhi", BloodGroup.A_POS, 60.0, null, 0, true);
        assertTrue(!underage.isEligibleToDonate(), "Underage donor should be ineligible");

        Donor underweight = new Donor(2, "Light", 22, "999", "Delhi", BloodGroup.A_POS, 45.0, null, 0, true);
        assertTrue(!underweight.isEligibleToDonate(), "Underweight donor should be ineligible");

        Donor recent = new Donor(3, "Recent", 25, "999", "Delhi", BloodGroup.A_POS, 65.0, LocalDate.now().minusDays(20), 1, true);
        assertTrue(!recent.isEligibleToDonate(), "Donor in 90-day cooldown should be ineligible");

        Donor valid = new Donor(4, "Valid", 25, "999", "Delhi", BloodGroup.A_POS, 65.0, LocalDate.now().minusDays(100), 1, true);
        assertTrue(valid.isEligibleToDonate(), "Eligible donor should pass validation");
    }

    private static void testJdbcSeedAndGenerics() throws BloodBankException {
        BloodBankService svc = createFreshService("test_seed");
        List<Donor> donors = svc.getAllDonors();
        assertEquals(6, donors.size(), "Seeded donor count should be 6");

        Map<Integer, Donor> byId = svc.indexById(donors);
        assertEquals(6, byId.size(), "Generic indexById should index all 6 donors");

        try {
            svc.registerDonor("Too Young", 15, "9876500000", "Delhi", BloodGroup.B_POS, 55.0);
            throw new AssertionError("Expected IneligibleDonorException");
        } catch (IneligibleDonorException expected) {
            assertTrue(expected.getMessage().contains("age"), "Expected age validation message");
        }
    }

    private static void testPriorityQueueAndTransactionalFulfillment() throws BloodBankException {
        BloodBankService svc = createFreshService("test_fulfill");
        List<BloodRequest> queue = svc.getAllRequestsPrioritized();
        assertTrue(!queue.isEmpty(), "Seeded requests should exist");
        assertEquals(BloodRequest.Urgency.CRITICAL, queue.get(0).getUrgency(), "CRITICAL request must be triaged first");

        int reqId = queue.get(0).getId();
        List<BloodUnit> issued = svc.fulfillRequest(reqId);
        assertEquals(1, issued.size(), "Should issue 1 compatible unit");
        assertEquals(BloodUnit.Status.ISSUED, issued.get(0).getStatus(), "Issued unit status must be ISSUED");
    }

    private static void testInsufficientStockRollback() throws BloodBankException {
        BloodBankService svc = createFreshService("test_rollback");
        BloodRequest huge = svc.submitRequest("AIIMS", "Emergency Patient", BloodGroup.AB_NEG, 50, BloodRequest.Urgency.CRITICAL);
        try {
            svc.fulfillRequest(huge.getId());
            throw new AssertionError("Expected InsufficientStockException");
        } catch (InsufficientStockException expected) {
            assertTrue(expected.getMessage().contains("Insufficient"), "Expected insufficient stock message");
        }
    }

    private static void testExpiryAuditSweep() throws BloodBankException {
        BloodBankService svc = createFreshService("test_audit");
        BloodBankService.AuditReport report = svc.runExpiryAndStockAudit();
        assertEquals(1, report.newlyExpiredUnits(), "Seeded expired unit should be swept");
    }
}
