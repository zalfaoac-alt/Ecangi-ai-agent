package org.ecangi.agent.e2e;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.ContextParams;
import android.content.Intent;
import android.database.Cursor;
import android.media.AudioFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.SynthesisCallback;
import android.speech.tts.SynthesisRequest;
import android.speech.tts.TextToSpeech;
import android.speech.tts.TextToSpeechService;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * A recognizer and a speaking engine for the voice tests, reached through Android's own services from the test package's
 * process. The test tells them what to answer and reads back what Eagle asked, through {@link #call}.
 * Java on purpose: the test package has no Kotlin library of its own.
 */
public class FakeVoice extends ContentProvider {
    public static final String AUTHORITY = "org.ecangi.agent.test.voice";
    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<String>());
    private static volatile RecognitionService.Callback listening;
    /** How long each piece of text is "spoken". */
    private static volatile int millis = 300;
    /** As an engine that refuses every voice on the phone and stays on its network voice. */
    private static volatile boolean onlyNetwork;

    @Override public Bundle call(String method, String arg, Bundle extras) {
        Bundle out = new Bundle();
        RecognitionService.Callback mind = listening;
        try {
            switch (method) {
                case "reset": LOG.clear(); listening = null; millis = 300; onlyNetwork = false; break;
                case "onlyNetwork": onlyNetwork = true; break;
                case "log": synchronized (LOG) { out.putStringArrayList("log", new ArrayList<>(LOG)); } break;
                case "length": millis = Integer.parseInt(arg); break;
                case "partial": if (mind != null) mind.partialResults(words(arg)); break;
                case "final": if (mind != null) { listening = null; mind.results(words(arg)); } break;
                case "error": if (mind != null) { listening = null; mind.error(Integer.parseInt(arg)); } break;
                default: throw new IllegalStateException(method);
            }
        } catch (RemoteException e) { throw new IllegalStateException(e); }
        out.putBoolean("listening", mind != null);
        return out;
    }

    private static Bundle words(String text) {
        Bundle out = new Bundle();
        out.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(text)));
        return out;
    }

    public static class Recognizer extends RecognitionService {
        @Override protected void onStartListening(Intent intent, Callback callback) {
            LOG.add("listen " + intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE) + " offline="
                + intent.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false));
            // As Android asks of every recognizer: the microphone is used in the name of the app that asked for it.
            // Before Android 12 there is no such naming.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) createContext(new ContextParams.Builder()
                .setNextAttributionSource(callback.getCallingAttributionSource()).build());
            try {
                callback.readyForSpeech(new Bundle());
                callback.rmsChanged(5f);
            } catch (RemoteException e) { throw new IllegalStateException(e); }
            listening = callback;
        }
        @Override protected void onStopListening(Callback callback) { LOG.add("stop"); }
        @Override protected void onCancel(Callback callback) { LOG.add("cancel"); listening = null; }
    }

    public static class Speaker extends TextToSpeechService {
        private static final int RATE = 16000;
        private static final int STEP_MS = 20;
        private volatile boolean stopped;

        @Override protected int onIsLanguageAvailable(String lang, String country, String variant) {
            return Arrays.asList("ara", "eng", "ar", "en").contains(lang)
                ? TextToSpeech.LANG_AVAILABLE : TextToSpeech.LANG_NOT_SUPPORTED;
        }
        @Override protected int onLoadLanguage(String lang, String country, String variant) {
            return onIsLanguageAvailable(lang, country, variant);
        }
        @Override protected String[] onGetLanguage() { return new String[]{"eng", "", ""}; }

        @Override public List<Voice> onGetVoices() {
            return Arrays.asList(voice("ar-net", "ar", true), voice("ar-one", "ar", false), voice("ar-two", "ar", false),
                voice("en-one", "en", false));
        }
        private static Voice voice(String name, String lang, boolean network) {
            return new Voice(name, new Locale(lang), Voice.QUALITY_NORMAL, Voice.LATENCY_NORMAL, network, new HashSet<String>());
        }
        @Override public int onIsValidVoiceName(String name) {
            if (onlyNetwork && !name.endsWith("-net")) return TextToSpeech.ERROR;
            for (Voice each : onGetVoices()) if (each.getName().equals(name)) return TextToSpeech.SUCCESS;
            return TextToSpeech.ERROR;
        }
        @Override public int onLoadVoice(String name) { return onIsValidVoiceName(name); }
        @Override public String onGetDefaultVoiceNameFor(String lang, String country, String variant) {
            if (lang.startsWith("ar")) return "ar-net";
            return lang.startsWith("en") ? "en-one" : null;
        }

        @Override protected void onStop() { stopped = true; }

        @Override protected void onSynthesizeText(SynthesisRequest request, SynthesisCallback callback) {
            stopped = false;
            String text = request.getCharSequenceText().toString();
            LOG.add("say " + request.getVoiceName() + " rate=" + request.getSpeechRate() + " " + text);
            callback.start(RATE, AudioFormat.ENCODING_PCM_16BIT, 1);
            int space = text.indexOf(' ');
            if (space > 0) callback.rangeStart(1, 0, space);
            byte[] silence = new byte[RATE / 1000 * STEP_MS * 2];
            boolean heard = true;  // a stop shows as a refused piece of sound, sometimes before onStop
            for (int done = 0; done < millis && heard; done += STEP_MS)
                heard = !stopped && callback.audioAvailable(silence, 0, silence.length) == TextToSpeech.SUCCESS;
            if (heard) callback.done(); else LOG.add("silenced");
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public Cursor query(Uri uri, String[] c, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
