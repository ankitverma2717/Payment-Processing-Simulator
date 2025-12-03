package com.payment.core.dto;

import jakarta.validation.constraints.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PaymentRequest {

    @NotBlank(message = "Merchant ID is required")
    @Size(max = 100, message = "Merchant ID must be less than 100 characters")
    private String merchantId;

    @NotBlank(message = "Merchant name is required")
    @Size(max = 100, message = "Merchant name must be less than 100 characters")
    private String merchantName;

    @NotBlank(message = "Customer ID is required")
    @Size(max = 100, message = "Customer ID must be less than 100 characters")
    private String customerId;

    @Email(message = "Invalid email format")
    @Size(max = 200, message = "Email must be less than 200 characters")
    private String customerEmail;

    @Pattern(regexp = "^\\+?[1-9]\\d{1,14}$", message = "Invalid phone number format")
    private String customerPhone;

    @NotNull(message = "Amount is required")
    @DecimalMin(value = "0.01", message = "Amount must be greater than 0")
    @Digits(integer = 15, fraction = 4, message = "Amount format is invalid")
    private BigDecimal amount;

    @NotBlank(message = "Currency is required")
    @Pattern(regexp = "^[A-Z]{3}$", message = "Currency must be 3-letter ISO code")
    private String currency;

    @Size(max = 500, message = "Description must be less than 500 characters")
    private String description;

    @NotBlank(message = "Card number is required")
    @Pattern(regexp = "^[0-9]{13,19}$", message = "Invalid card number")
    private String cardNumber;

    @NotBlank(message = "CVV is required")
    @Pattern(regexp = "^[0-9]{3,4}$", message = "Invalid CVV")
    private String cvv;

    @NotBlank(message = "Expiry date is required")
    @Pattern(regexp = "^(0[1-9]|1[0-2])/([0-9]{2})$", message = "Invalid expiry date format (MM/YY)")
    private String expiryDate;

    @Pattern(regexp = "^((25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\\.){3}(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)$", message = "Invalid IP address")
    private String ipAddress;

    @Size(max = 500, message = "User agent must be less than 500 characters")
    private String userAgent;

    @Size(max = 50, message = "Country must be less than 50 characters")
    private String country;

    @Size(max = 100, message = "City must be less than 100 characters")
    private String city;

    // Mask sensitive data in logs
    public String getMaskedCardNumber() {
        if (cardNumber == null || cardNumber.length() < 4) {
            return "****";
        }
        return "****" + cardNumber.substring(cardNumber.length() - 4);
    }

    public String getCardLast4() {
        if (cardNumber == null || cardNumber.length() < 4) {
            return "";
        }
        return cardNumber.substring(cardNumber.length() - 4);
    }

    public String getCardBrand() {
        if (cardNumber == null || cardNumber.isEmpty()) {
            return "UNKNOWN";
        }

        char firstDigit = cardNumber.charAt(0);
        switch (firstDigit) {
            case '4':
                return "VISA";
            case '5':
                return "MASTERCARD";
            case '3':
                return cardNumber.charAt(1) == '7' ? "AMEX" : "UNKNOWN";
            case '6':
                return "DISCOVER";
            default:
                return "UNKNOWN";
        }
    }
}
