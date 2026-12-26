package com.sixpay.payment.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("sixpay.payment.financial")
public record PaymentFinancialProperties(boolean multiEntryEnabled) { }
