package com.erhms.user.validation;

import java.util.regex.Pattern;

public final class GmailAddress {
    public static final String REGEXP = "[A-Za-z0-9.!#$%&'*+/=?^_\u0060{|}~-]+@[gG][mM][aA][iI][lL]\\.[cC][oO][mM]";
    public static final String MESSAGE = "Email phải có đuôi @gmail.com.";
    private static final Pattern FORMAT = Pattern.compile(REGEXP);

    private GmailAddress() {}

    public static boolean isValid(String email) {
        return email != null && email.length() <= 190 && FORMAT.matcher(email).matches();
    }
}
