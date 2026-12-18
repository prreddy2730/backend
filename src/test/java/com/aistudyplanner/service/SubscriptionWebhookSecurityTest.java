package com.aistudyplanner.service;

import com.aistudyplanner.exception.PaymentVerificationException;
import com.aistudyplanner.model.PaymentStatus;
import com.aistudyplanner.model.PlanType;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.model.entity.Subscription;
import com.aistudyplanner.repository.StudentRepository;
import com.aistudyplanner.repository.SubscriptionRepository;
import com.razorpay.RazorpayClient;
import com.razorpay.Utils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Razorpay Webhook Signature & Replay Security Tests")
class SubscriptionWebhookSecurityTest {

    private static final String WEBHOOK_SECRET = "whsec_test_secret_12345";

    @Mock
    private SubscriptionRepository subscriptionRepository;

    @Mock
    private StudentRepository studentRepository;

    @Mock
    private RazorpayClient razorpayClient;

    private RazorpayService razorpayService;
    private SubscriptionService subscriptionService;

    private Student student;
    private Subscription subscription;

    @BeforeEach
    void setUp() {
        razorpayService = new RazorpayService(razorpayClient);
        ReflectionTestUtils.setField(razorpayService, "keySecret", "key_secret_test");
        ReflectionTestUtils.setField(razorpayService, "webhookSecret", WEBHOOK_SECRET);

        subscriptionService = new SubscriptionService(subscriptionRepository, studentRepository, razorpayService);
        ReflectionTestUtils.setField(subscriptionService, "keyId", "rzp_test_123");

        student = Student.builder()
                .id(UUID.randomUUID())
                .firebaseUid("fb-uid-1")
                .email("payer@example.com")
                .isPremium(false)
                .build();

        subscription = Subscription.builder()
                .id(UUID.randomUUID())
                .student(student)
                .planType(PlanType.PREMIUM_MONTHLY)
                .razorpayOrderId("order_ABC123")
                .amountPaise(29900)
                .currency("INR")
                .status(PaymentStatus.CREATED)
                .build();
    }

    private String sampleCapturedPayload(int amountPaise) {
        return """
                {
                  "event": "payment.captured",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_XYZ789",
                        "order_id": "order_ABC123",
                        "amount": %d,
                        "currency": "INR"
                      }
                    }
                  }
                }
                """.formatted(amountPaise);
    }

    @Test
    @DisplayName("Rejects webhook with missing or invalid signature without activating subscription")
    void rejectsForgedWebhook() {
        String payload = sampleCapturedPayload(29900);

        assertThatThrownBy(() -> subscriptionService.handleWebhook(payload, "forged_signature"))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("Invalid Razorpay webhook signature");

        assertThatThrownBy(() -> subscriptionService.handleWebhook(payload, null))
                .isInstanceOf(PaymentVerificationException.class);

        verifyNoInteractions(subscriptionRepository, studentRepository);
        assertThat(student.getIsPremium()).isFalse();
        assertThat(subscription.getStatus()).isEqualTo(PaymentStatus.CREATED);
    }

    @Test
    @DisplayName("Fails closed when webhook secret is unconfigured")
    void failsClosedWhenWebhookSecretMissing() throws Exception {
        ReflectionTestUtils.setField(razorpayService, "webhookSecret", "");
        String payload = sampleCapturedPayload(29900);
        String sig = Utils.getHash(payload, "some_secret");

        assertThatThrownBy(() -> subscriptionService.handleWebhook(payload, sig))
                .isInstanceOf(PaymentVerificationException.class);

        verifyNoInteractions(subscriptionRepository, studentRepository);
    }

    @Test
    @DisplayName("Activates subscription on valid signature and prevents replay from extending expiry")
    void activatesOnValidSignatureAndBlocksReplayExtension() throws Exception {
        String payload = sampleCapturedPayload(29900);
        String validSignature = Utils.getHash(payload, WEBHOOK_SECRET);

        when(subscriptionRepository.findByRazorpayOrderId("order_ABC123")).thenReturn(Optional.of(subscription));

        subscriptionService.handleWebhook(payload, validSignature);

        assertThat(subscription.getStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(subscription.getRazorpayPaymentId()).isEqualTo("pay_XYZ789");
        assertThat(student.getIsPremium()).isTrue();
        OffsetDateTime firstExpiry = subscription.getExpiresAt();
        assertThat(firstExpiry).isNotNull();

        // Simulate replaying the exact same signed webhook days later
        OffsetDateTime fixedExpiry = OffsetDateTime.now().plusDays(10);
        subscription.setExpiresAt(fixedExpiry);
        clearInvocations(studentRepository, subscriptionRepository);

        subscriptionService.handleWebhook(payload, validSignature);

        assertThat(subscription.getExpiresAt()).isEqualTo(fixedExpiry);
        verify(studentRepository, never()).save(any());
        verify(subscriptionRepository, never()).save(any());
    }

    @Test
    @DisplayName("Rejects webhook when captured amount is less than order amount")
    void rejectsUnderpaidWebhook() throws Exception {
        String payload = sampleCapturedPayload(100);
        String validSignature = Utils.getHash(payload, WEBHOOK_SECRET);

        when(subscriptionRepository.findByRazorpayOrderId("order_ABC123")).thenReturn(Optional.of(subscription));

        assertThatThrownBy(() -> subscriptionService.handleWebhook(payload, validSignature))
                .isInstanceOf(PaymentVerificationException.class)
                .hasMessageContaining("amount");

        assertThat(student.getIsPremium()).isFalse();
        assertThat(subscription.getStatus()).isEqualTo(PaymentStatus.CREATED);
    }
}
