package dev.notune.transcribe;

/** Another app with a keyboard of its own, to switch to. */
public final class OtherApp {
    private OtherApp() { }

    /** Never used; it makes this app one that has a keyboard. */
    public static class Keyboard extends android.inputmethodservice.InputMethodService { }
}
