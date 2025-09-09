package com.example.smsforwardapp;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;

public class MainActivity extends AppCompatActivity {

    private TextView textView;
    private static final int REQ_SMS = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        textView = findViewById(R.id.textView);

        ActivityCompat.requestPermissions(
                this,
                new String[]{ Manifest.permission.RECEIVE_SMS },
                REQ_SMS
        );

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS)
                == PackageManager.PERMISSION_GRANTED) {
            textView.setText("Ready. Incoming SMS will be forwarded.");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_SMS) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                
                textView.setText("Ready. Incoming SMS will be forwarded.");
            } else {
                Toast.makeText(this, "RECEIVE_SMS permission is required.", Toast.LENGTH_LONG).show();
                textView.setText("Permission denied.");
            }
        }
    }
}
