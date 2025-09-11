package com.example.smsforwardapp;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SmsReceiver extends BroadcastReceiver {

    private static final String TAG   = "SmsReceiver";
    private static final String PREFS = "sms_forwarder_dedupe";
    private static final String WEBHOOK_URL = "https://eoqh54dgqddw7rb.m.pipedream.net/";

    

    // Process broadcasts one at a time to avoid races
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    // Optional OTP filter: 4–8 digits followed by "is the OTP"
//    private static final Pattern OTP_PATTERN = Pattern.compile("\\b\\d{4,8}\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern OTP_PATTERN =
            Pattern.compile("\\b(\\d{4,8})\\b(?=\\s+is\\s+the\\s+OTP)", Pattern.CASE_INSENSITIVE);

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) return;

        final PendingResult pendingResult = goAsync();

        EXEC.execute(() -> {
            try {
                SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
                if (parts == null || parts.length == 0) {
                    return; // finally will finish()
                }

                // Stitch multipart body and collect metadata
                StringBuilder bodyBuilder = new StringBuilder();
                String address = parts[0].getOriginatingAddress();
                long timestamp = 0L;

                for (SmsMessage smsPart : parts) {
                    if (smsPart == null) continue;
                    String seg = smsPart.getMessageBody();
                    if (seg != null) bodyBuilder.append(seg);
                    timestamp = Math.max(timestamp, smsPart.getTimestampMillis());
                    if (address == null) address = smsPart.getOriginatingAddress();
                }
                String body = bodyBuilder.toString();

                // Dedupe per (from | ts | bodyHash)
                SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                String key = (address == null ? "" : address) + "|" + timestamp + "|" + body.hashCode();
                if (sp.getBoolean(key, false)) {
                    Log.i(TAG, "Duplicate message suppressed");
                    return;
                }

                // (Optional) Only forward OTP-looking messages. Remove this block to forward ALL.
                Matcher matcher = OTP_PATTERN.matcher(body);
                String otp = null;
                if (matcher.find()) {
                    otp = matcher.group(1);
                } else {
                    Log.i(TAG, "No OTP pattern found; skipping forwarding");
                    return;
                }

                // Build payload
                SimpleDateFormat isoFmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US);
                JSONObject json = new JSONObject();
                json.put("from", address);
                json.put("body", body);
                // if (otp != null) json.put("otp", otp);
                // if otp not present send ""
                json.put("otp", otp != null ? otp : "");
                json.put("recieved_at", isoFmt.format(new Date(timestamp)));

                // Send
                postJson(WEBHOOK_URL, json.toString());

                // Mark as sent
                sp.edit().putBoolean(key, true).apply();

            } catch (Exception e) {
                Log.e(TAG, "Error handling incoming SMS", e);
            } finally {
                // IMPORTANT: call finish() exactly once
                try {
                    pendingResult.finish();
                } catch (IllegalStateException ise) {
                    // Guard in case the system finished it (rare), but don't crash
                    Log.w(TAG, "pendingResult.finish() already called", ise);
                }
            }
        });
    }

    private void postJson(String urlStr, String jsonBody) throws Exception {
        HttpURLConnection conn = null;
        try {
            Log.d(TAG, "Attempting to connect to: " + urlStr);
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(15000); // Increased timeout to 15 seconds
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            
            // Log request details
            Log.d(TAG, "Sending POST request to: " + urlStr);
            Log.d(TAG, "Request body: " + jsonBody);
            
            // Write request body
            try (OutputStream os = conn.getOutputStream()) {
                byte[] input = jsonBody.getBytes(StandardCharsets.UTF_8);
                os.write(input, 0, input.length);
            }
            
            // Get response
            int responseCode = conn.getResponseCode();
            String responseMessage = conn.getResponseMessage();
            Log.i(TAG, String.format("Response code: %d, message: %s", responseCode, responseMessage));
            
            // Read error stream if response code is not 2xx
            if (responseCode < 200 || responseCode >= 300) {
                String errorResponse = "";
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(conn.getErrorStream(), StandardCharsets.UTF_8))) {
                    String responseLine;
                    StringBuilder response = new StringBuilder();
                    while ((responseLine = br.readLine()) != null) {
                        response.append(responseLine.trim());
                    }
                    errorResponse = response.toString();
                } catch (Exception e) {
                    Log.e(TAG, "Error reading error stream", e);
                }
                throw new IOException(String.format("Server returned HTTP response code: %d, message: %s, response: %s", 
                    responseCode, responseMessage, errorResponse));
            }
            
        } catch (Exception e) {
            String errorMsg = "Error sending request to " + urlStr + ": " + e.getMessage();
            Log.e(TAG, errorMsg, e);
            throw new IOException(errorMsg, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
