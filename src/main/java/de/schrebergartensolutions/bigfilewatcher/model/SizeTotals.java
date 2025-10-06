package de.schrebergartensolutions.bigfilewatcher.model;

public record SizeTotals(long logical, long allocated) {
    public boolean isZero() {
        return logical == 0L && allocated == 0L;
    }
}
