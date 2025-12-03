package com.payment.core.validator;

import com.payment.core.dto.PaymentRequest;
import com.payment.core.exception.PaymentValidationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;

@Slf4j
@Component
public class PaymentValidator {

    private static final BigDecimal MAX_TRANSACTION_AMOUNT = new BigDecimal("100000.00");
    private static final BigDecimal MIN_TRANSACTION_AMOUNT = new BigDecimal("0.01");

    public void validate(PaymentRequest request) {
        validateAmount(request.getAmount());
        validateCurrency(request.getCurrency());
        validateCardExpiry(request.getExpiryDate());
        validateCardNumber(request.getCardNumber());
        log.debug("Payment validation successful for merchant: {}", request.getMerchantId());
    }

    private void validateAmount(BigDecimal amount) {
        if (amount == null) {
            throw new PaymentValidationException("Amount cannot be null");
        }

        if (amount.compareTo(MIN_TRANSACTION_AMOUNT) < 0) {
            throw new PaymentValidationException(
                    String.format("Amount must be at least %s", MIN_TRANSACTION_AMOUNT));
        }

        if (amount.compareTo(MAX_TRANSACTION_AMOUNT) > 0) {
            throw new PaymentValidationException(
                    String.format("Amount cannot exceed %s", MAX_TRANSACTION_AMOUNT));
        }

        // Check for too many decimal places
        if (amount.scale() > 2) {
            throw new PaymentValidationException("Amount cannot have more than 2 decimal places");
        }
    }

    private void validateCurrency(String currency) {
        if (currency == null || currency.trim().isEmpty()) {
            throw new PaymentValidationException("Currency is required");
        }

        // Basic currency validation - extend with actual supported currencies
        String[] supportedCurrencies = { "USD", "EUR", "GBP", "INR", "AUD", "CAD", "JPY" };
        boolean isSupported = false;

        for (String supported : supportedCurrencies) {
            if (supported.equals(currency.toUpperCase())) {
                isSupported = true;
                break;
            }
        }

        if (!isSupported) {
            throw new PaymentValidationException("Currency not supported: " + currency);
        }
    }

    private void validateCardExpiry(String expiryDate) {
        if (expiryDate == null || expiryDate.trim().isEmpty()) {
            throw new PaymentValidationException("Card expiry date is required");
        }

        try {
            DateTimeFormatter formatter = DateTimeFormatter.ofPattern("MM/yy");
            YearMonth expiry = YearMonth.parse(expiryDate, formatter);
            YearMonth now = YearMonth.now();

            if (expiry.isBefore(now)) {
                throw new PaymentValidationException("Card has expired");
            }

            // Check if expiry is too far in the future (more than 10 years)
            YearMonth maxExpiry = now.plusYears(10);
            if (expiry.isAfter(maxExpiry)) {
                throw new PaymentValidationException("Invalid card expiry date");
            }

        } catch (Exception e) {
            throw new PaymentValidationException("Invalid card expiry format. Use MM/YY");
        }
    }

    private void validateCardNumber(String cardNumber) {
        if (cardNumber == null || cardNumber.trim().isEmpty()) {
            throw new PaymentValidationException("Card number is required");
        }

        // Remove spaces and hyphens
        String cleanCardNumber = cardNumber.replaceAll("[\\s-]", "");

        // Check length
        if (cleanCardNumber.length() < 13 || cleanCardNumber.length() > 19) {
            throw new PaymentValidationException("Invalid card number length");
        }

        // Luhn algorithm validation
        if (!isValidLuhn(cleanCardNumber)) {
            throw new PaymentValidationException("Invalid card number (failed Luhn check)");
        }
    }

    /**
     * Luhn algorithm to validate card numbers
     */
    private boolean isValidLuhn(String cardNumber) {
        int sum = 0;
        boolean alternate = false;

        for (int i = cardNumber.length() - 1; i >= 0; i--) {
            int digit = Character.getNumericValue(cardNumber.charAt(i));

            if (digit < 0 || digit > 9) {
                return false;
            }

            if (alternate) {
                digit *= 2;
                if (digit > 9) {
                    digit = (digit % 10) + 1;
                }
            }

            sum += digit;
            alternate = !alternate;
        }

        return (sum % 10 == 0);
    }
}
