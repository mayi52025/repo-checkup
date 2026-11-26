package com.repocheckup.model;

public record AiAdvice(boolean enabled, String provider, String model, String text, String error) {
}
