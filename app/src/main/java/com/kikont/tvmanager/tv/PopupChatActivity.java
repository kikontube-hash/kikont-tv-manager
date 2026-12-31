package com.kikont.tvmanager.tv;

import android.os.Bundle;
import android.view.KeyEvent;

import androidx.appcompat.app.AppCompatActivity;

public class PopupChatActivity extends AppCompatActivity {

    private ChatViewHelper chatHelper;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chatHelper = new ChatViewHelper(this, this::finish);
        setContentView(chatHelper.buildView());
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (chatHelper != null && chatHelper.handleRemoteKey(keyCode)) {
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (chatHelper != null) chatHelper.destroy();
        super.onDestroy();
    }
}
