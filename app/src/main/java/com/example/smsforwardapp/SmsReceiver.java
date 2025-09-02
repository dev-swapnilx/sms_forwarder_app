package com.example.smsforwardapp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Log;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.Executors;

public class SmsReceiver extends BroadcastReceiver {

    // Your webhook
    private static final String WEBHOOK_URL = "https://eoqh54dgqddw7rb.m.pipedream.net/";
    private static final String TAG = "SmsReceiver";
    private static final String PREFS = "sms_forwarder_dedupe";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;

        final PendingResult pendingResult = goAsync();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                // Collect all message parts
                SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
                if (msgs == null || msgs.length == 0) {
                    pendingResult.finish();
                    return;
                }

                String address = msgs[0].getOriginatingAddress();
                long timestamp = 0L;
                StringBuilder bodyBuilder = new StringBuilder();
                for (SmsMessage m : msgs) {
                    if (m == null) continue;
                    if (m.getOriginatingAddress() != null) address = m.getOriginatingAddress();
                    if (m.getMessageBody() != null) bodyBuilder.append(m.getMessageBody());
                    timestamp = Math.max(timestamp, m.getTimestampMillis());
                }
                String body = bodyBuilder.toString();

                // Filter for "swapnil"
                if (body == null || !body.toLowerCase(Locale.ROOT).contains("swapnil")) {
                    pendingResult.finish();
                    return;
                }

                // De-dupe: avoid re-sending the same SMS (simple key)
                String key = (address == null ? "" : address) + "|" + timestamp + "|" + body.hashCode();
                SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                if (sp.getBoolean(key, false)) {
                    // Already sent
                    pendingResult.finish();
                    return;
                }

                // Build JSON payload
                JSONObject json = new JSONObject();
                json.put("from", address);
                json.put("body", body);
                json.put("timestamp", timestamp);

                // POST to webhook
                postJson(WEBHOOK_URL, json.toString());

                // Mark as sent
                sp.edit().putBoolean(key, true).apply();

            } catch (Exception e) {
                Log.e(TAG, "Error handling SMS", e);
            } finally {
                pendingResult.finish();
            }
        });
    }

    private void postJson(String urlStr, String jsonBody) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }

            // Force the request/response cycle to complete
            int code = conn.getResponseCode();
            Log.i(TAG, "Webhook response code: " + code);
        } finally {
            conn.disconnect();
        }
    }
}
