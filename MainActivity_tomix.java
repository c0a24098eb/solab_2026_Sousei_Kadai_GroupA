package com.example.myfirstapplication;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class MainActivity extends AppCompatActivity {
    private EditText inputText;
    private Button sendButton;
    private TextView responseText;
    private TextView usedWordsText;
    private ScrollView historyScrollView;
    private final OkHttpClient ai_client = new OkHttpClient();

    private static final String API_KEY = "1alOrQMaL7bNFoaGRfTPU0Pk3vVIYF2p2gePxlkywVCNWPAMcnmjJQQJ99BJACYeBjFXJ3w3AAABACOGwjUi";
    private static final String URL = "https://aoai-solab202510.openai.azure.com/openai/responses?api-version=2025-04-01-preview";
    private static final String ENDPOINT = "https://aoai-solab202510.openai.azure.com/";
    private static final String DEPLOYMENT_ID = "gpt-6-luna";

    private VoicevoxPlayer voicevoxPlayer;

    private final StringBuilder gameHistory = new StringBuilder();
    private final List<String> usedWords = new ArrayList<>();
    private boolean isGameOver = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        inputText = findViewById(R.id.inputText);
        sendButton = findViewById(R.id.sendButton);
        responseText = findViewById(R.id.responseText);
        usedWordsText = findViewById(R.id.usedWordsText);
        historyScrollView = findViewById(R.id.historyScrollView);

        sendButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String userInput = inputText.getText().toString().trim();
                if (userInput.isEmpty()) return;

                // 1. 勝敗決定後の処理：「もう一度」等と入力されるまではしりとりを開始しない
                if (isGameOver) {
                    if (isRestartCommand(userInput)) {
                        // 「もう一度」入力時：使用済み単語を全てリセットして対戦再スタート
                        usedWords.clear();
                        isGameOver = false;
                        updateUsedWordsDisplay();
                        gameHistory.append("【システム】 新しいゲームを開始します！最初の単語を入力してください。\n\n");
                        responseText.setText(gameHistory.toString());
                        scrollToBottom();
                        inputText.setText("");
                    } else {
                        // 「もう一度」以外の入力：しりとりを開始しない
                        gameHistory.append("【システム】 勝敗が決まっています。『もう一度』と入力して新しいゲームを開始してください。\n\n");
                        responseText.setText(gameHistory.toString());
                        scrollToBottom();
                        inputText.setText("");
                    }
                    return;
                }

                // 2. 試合中にリセット要求コマンドが入力された場合
                if (isRestartCommand(userInput)) {
                    usedWords.clear();
                    gameHistory.setLength(0);
                    gameHistory.append("【システム】 ゲームをリセットしました！単語を入力してください。\n\n");
                    responseText.setText(gameHistory.toString());
                    updateUsedWordsDisplay();
                    scrollToBottom();
                    inputText.setText("");
                    return;
                }

                // 3. 試合中の処理
                // 過去のターンで既に出た単語かチェック
                boolean isDuplicate = usedWords.contains(userInput);

                if (isSurrender(userInput) || endsWithN(userInput) || isDuplicate) {
                    isGameOver = true;
                }

                // AIに渡す「過去のターンで出た単語リスト」を作成（今回の入力を含めないリスト）
                List<String> previousWords = new ArrayList<>(usedWords);

                // 今回の単語を履歴リストに追加
                usedWords.add(userInput);

                updateUsedWordsDisplay();
                gameHistory.append("【あなた】 ").append(userInput).append("\n\n");
                responseText.setText(gameHistory.toString() + "【AI】 考え中…");
                scrollToBottom();

                sendMessage(userInput, previousWords);
                inputText.setText("");
            }
        });

        voicevoxPlayer = new VoicevoxPlayer();
        updateUsedWordsDisplay();
    }

    private void updateUsedWordsDisplay() {
        if (usedWords.isEmpty()) {
            usedWordsText.setText(isGameOver ? "（ゲーム終了：『もう一度』で単語リセット＆スタート）" : "（まだ単語はありません）");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < usedWords.size(); i++) {
                if (i > 0) {
                    sb.append(" → ");
                }
                sb.append(usedWords.get(i));
            }
            if (isGameOver) {
                sb.append(" [勝敗決定：『もう一度』でリセット]");
            }
            usedWordsText.setText(sb.toString());
        }
    }

    private static boolean isRestartCommand(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.equals("もう一度") || t.equals("もういちど") || t.equals("もういっかい")
                || t.equals("もう一回") || t.equals("しりとりしよう") || t.equals("最初から") || t.equals("リセット");
    }

    private static boolean endsWithN(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String t = text.trim();
        char lastChar = t.charAt(t.length() - 1);
        return lastChar == 'ん' || lastChar == 'ン';
    }

    private static boolean isSurrender(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.equals("降参") || t.equals("こうさん") || t.equals("降参です") || t.equals("降参します")
                || t.equals("まいった") || t.equals("参った") || t.equals("ギブアップ") || t.equals("負けました")
                || t.equals("あきらめる") || t.equals("参りました");
    }

    private static String extractWord(String text) {
        if (text == null) return "";
        int start = text.indexOf('『');
        int end = text.indexOf('』');
        if (start != -1 && end != -1 && end > start) {
            return text.substring(start + 1, end);
        }
        return text;
    }

    private void scrollToBottom() {
        if (historyScrollView != null) {
            historyScrollView.post(() -> historyScrollView.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void sendMessage(String message, List<String> previousWords) {
        JSONObject jsonBody = new JSONObject();
        try {
            String instructions = "あなたはユーザーとしりとり対戦をするAIです。\n"
                    + "【しりとりルール】\n"
                    + "1. ユーザーが出した単語（漢字・ひらがな・カタカナ・伸ばし棒・濁点等を含む）の正しい読みを判定し、最後の文字から始まる名詞を返答してください。\n"
                    + "2. 【伸ばし棒『ー』のルール】単語の末尾が伸ばし棒『ー』で終わる場合（例：『タクシー』『ルビー』『コーヒー』）、伸ばし棒の「直前」の文字（『シ』『ビ』『ヒ』）から始まる名詞を出してください。\n"
                    + "3. 【小文字のルール】単語の末尾が小文字（ぁ, ぃ, ぅ, ぇ, ぉ, ゃ, ゅ, ょ, っ, ゎ 等）で終わる場合（例：『ラッキョウ』『キャッチ』）、それを大文字に変換した文字（『ヨ』『チ』）から始まる名詞を出してください。\n"
                    + "4. 【濁点・半濁点のルール】濁点・半濁点付きの文字で終わる場合（例：『りんご』→『ご』、『ルビー』→『ビ』）、その濁点・半濁点付きの文字から始まる名詞を出してください。\n"
                    + "5. 【重複禁止ルール】これまでのターンで使用された過去の単語リスト: " + previousWords.toString() + "。ユーザーの今回の入力は『" + message + "』です。"
                    + "ユーザーの今回の入力『" + message + "』が過去の単語リスト " + previousWords.toString() + " に含まれている場合、またはあなたが過去の単語リストにある単語を出してしまう場合は敗北を宣言し、『もう一度』と入力するよう案内してください。\n"
                    + "6. 【勝敗・「ん」・降参のルール】語尾が「ん」で終わる単語が出た場合、または相手が「降参です」「負けました」「参った」と言った場合は勝敗を宣言してゲームを終了し、『もう一度』と入力すると新しいゲームが始まると伝えてください。\n"
                    + "7. 【確率によるAI自爆ルール】10〜20%の確率で、うっかり語尾が「ん」で終わる単語（例：『みかん』『きりん』等）を出してしまい、「あっ、『ん』がついてしまいました！私の負けです！『もう一度』と入力すると新しいゲームが始まります」のように自分（AI）の負けを認めてください。\n"
                    + "8. 返答フォーマット：「『単語名』！次は『〇』から始まる言葉です！」のように、あなたが出した単語と次に繋げる文字を『』付きで分かりやすく提示してください。「〜のだ」「〜なのだ」といった語尾は絶対に使用しないでください。";

            jsonBody.put("model", DEPLOYMENT_ID);
            jsonBody.put("instructions", instructions);
            jsonBody.put("input", message);
            Log.d("message", jsonBody.toString());
        } catch (JSONException e) {
            e.printStackTrace();
        }

        RequestBody body = RequestBody.create(jsonBody.toString(), MediaType.parse("application/json"));

        Request request = new Request.Builder()
                .url(URL)
                .addHeader("Content-Type", "application/json")
                .addHeader("api-key", API_KEY)
                .post(body)
                .build();

        ai_client.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                e.printStackTrace();
                runOnUiThread(() -> {
                    gameHistory.append("【システム】 エラーが発生しました: ").append(e.getMessage()).append("\n\n");
                    responseText.setText(gameHistory.toString());
                    scrollToBottom();
                });
            }

            @Override
            public void onResponse(Call call, Response response) throws IOException {
                if (response.isSuccessful()) {
                    String responseBody = response.body().string();
                    try {
                        JSONObject jsonResponse = new JSONObject(responseBody);
                        String content = extractOutputText(jsonResponse);
                        String extractedWord = extractWord(content);

                        // AIが出した単語の重複チェックおよび「ん」自爆・勝敗・ゲーム終了判定
                        if (endsWithN(extractedWord) || usedWords.contains(extractedWord) || content.contains("負け") || content.contains("勝ち") || content.contains("降参") || content.contains("ゲーム終了")) {
                            isGameOver = true;
                        } else if (!extractedWord.isEmpty()) {
                            usedWords.add(extractedWord);
                        }

                        runOnUiThread(() -> {
                            updateUsedWordsDisplay();
                            gameHistory.append("【AI】 ").append(content).append("\n\n");
                            responseText.setText(gameHistory.toString());
                            scrollToBottom();

                            int speakerId = 1;
                            voicevoxPlayer.synthesizeAndPlay(content, speakerId, new VoicevoxPlayer.VoicevoxCallback() {
                                @Override
                                public void onSuccess() {
                                    Log.d("VoicevoxPlayer", "音声再生開始");
                                }

                                @Override
                                public void onPlayComplete() {
                                    Log.d("VoicevoxPlayer", "音声再生完了");
                                }

                                @Override
                                public void onFailure(String error) {
                                    Log.e("VoicevoxPlayer", "音声再生エラー: " + error);
                                    runOnUiThread(() -> {
                                        gameHistory.append("(音声再生エラー: ").append(error).append(")\n\n");
                                        responseText.setText(gameHistory.toString());
                                        scrollToBottom();
                                    });
                                }
                            });
                        });
                    } catch (JSONException e) {
                        e.printStackTrace();
                        runOnUiThread(() -> {
                            gameHistory.append("【システム】 JSONの解析に失敗しました: ").append(e.getMessage()).append("\n\n");
                            responseText.setText(gameHistory.toString());
                            scrollToBottom();
                        });
                    }
                } else {
                    String errorBody = response.body() != null ? response.body().string() : "";
                    Log.e("MainActivity", "APIエラー: " + response.code() + " " + errorBody);
                    runOnUiThread(() -> {
                        gameHistory.append("【システム】 APIエラー: ").append(response.code()).append("\n\n");
                        responseText.setText(gameHistory.toString());
                        scrollToBottom();
                    });
                }
            }
        });
    }

    private static String extractOutputText(JSONObject jsonResponse) throws JSONException {
        if (jsonResponse.has("output_text") && !jsonResponse.isNull("output_text")) {
            return jsonResponse.getString("output_text");
        }
        if (jsonResponse.has("choices")) {
            return jsonResponse.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content");
        }
        JSONArray output = jsonResponse.optJSONArray("output");
        if (output != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < output.length(); i++) {
                JSONObject item = output.optJSONObject(i);
                if (item != null && "message".equals(item.optString("type"))) {
                    JSONArray content = item.optJSONArray("content");
                    if (content != null) {
                        for (int j = 0; j < content.length(); j++) {
                            JSONObject part = content.optJSONObject(j);
                            if (part != null && "output_text".equals(part.optString("type"))) {
                                sb.append(part.optString("text"));
                            }
                        }
                    }
                }
            }
            if (sb.length() > 0) {
                return sb.toString();
            }
        }
        throw new JSONException("応答にテキストが含まれていません");
    }

    @Override
    protected void onDestroy() {
        if (voicevoxPlayer != null) {
            voicevoxPlayer.release();
        }
        super.onDestroy();
    }
}