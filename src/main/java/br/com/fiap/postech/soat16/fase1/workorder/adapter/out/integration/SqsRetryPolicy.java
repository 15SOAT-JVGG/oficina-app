package br.com.fiap.postech.soat16.fase1.workorder.adapter.out.integration;

final class SqsRetryPolicy {
    private static final int MAX_VISIBILITY_SECONDS = 300;

    private SqsRetryPolicy() {
    }

    static int visibilitySeconds(String receiveCount) {
        int attempts;
        try {
            attempts = Math.max(1, Integer.parseInt(receiveCount));
        } catch (NumberFormatException exception) {
            attempts = 1;
        }
        return Math.min(MAX_VISIBILITY_SECONDS, 2 << Math.min(attempts - 1, 8));
    }
}
