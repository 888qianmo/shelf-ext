package com.coloros.assistantscreen.card;

public class CardLimitHelper {
    public int getMaxCount() { return 5; }
    public int getMaxWidth() { return 40; }
    public int getMinCount() { return 2; }
    public boolean canAddCard() { return false; }
    public boolean isFull() { return true; }
}
