package com.mojang.blaze3d.platform;

/** A single in-memory owner, independent of SDL. */
public class TextInputManager {
    public Object owner;
    public void startTextInput(Object next) {
        owner = next;
    }
    public void stopTextInput(Object previous) {
        if (owner == previous) owner = null;
    }
}
