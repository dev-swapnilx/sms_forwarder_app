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
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SmsReceiver extends BroadcastReceiver {

    // Your webhook
    private static final String WEBHOOK_URL = "https://eoqh54dgqddw7rb.m.pipedream.net/";
    private static final String TAG  = "SmsReceiver";
    private static final String PREFS = "sms_forwarder_dedupe";

    // OTP regex: 4-8 digits that appear just before “is the OTP”
    private static final Pattern OTP_PATTERN =
            Pattern.compile("\\b(\\d{4,8})\\b(?=\\s+is\\s+the\\s+OTP)", Pattern.CASE_INSENSITIVE);

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;

        final PendingResult pr = goAsync();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
                if (parts == null || parts.length == 0) { pr.finish(); return; }

                /* ---------- reconstruct full SMS ---------- */
                StringBuilder bodyBuilder = new StringBuilder();
                String from = parts[0].getOriginatingAddress();
                long ts = 0L;
                for (SmsMessage m : parts) {
                    if (m == null) continue;
                    bodyBuilder.append(m.getMessageBody());
                    ts = Math.max(ts, m.getTimestampMillis());
                    if (m.getOriginatingAddress() != null) from = m.getOriginatingAddress();
                }
                String body = bodyBuilder.toString();
                /* ------------------------------------------ */

                /* ---------- filter & extract OTP ---------- */
                Matcher m = OTP_PATTERN.matcher(body);
                if (!m.find()) { pr.finish(); return; }        // not an OTP message
                String otp = m.group(1);
                /* ------------------------------------------ */

                /* ---------- de-dupe (body hash) ---------- */
                String key = String.valueOf(body.hashCode());
                SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                if (sp.getBoolean(key, false)) { pr.finish(); return; }
                /* ------------------------------------------ */

                /* ---------- build JSON payload ---------- */
                String isoTime = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
                        .format(new Date(ts));

                JSONObject json = new JSONObject();
                json.put("from", from);
                json.put("body", body);
                json.put("otp",  otp);
                json.put("timestamp", isoTime);
                /* ----------------------------------------- */

                postJson(json.toString());
                sp.edit().putBoolean(key, true).apply();       // mark forwarded

            } catch (Exception e) {
                Log.e(TAG, "Error in receiver", e);
            } finally {
                pr.finish();
            }
        });
    }

    private void postJson(String body) throws Exception {
        URL u = new URL(WEBHOOK_URL);
        HttpURLConnection c = (HttpURLConnection) u.openConnection();
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            Log.i(TAG, "Webhook code: " + c.getResponseCode());
        } finally {
            c.disconnect();
        }
    }
}
