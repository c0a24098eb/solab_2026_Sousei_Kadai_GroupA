package com.example.gptvoicevoxapplication;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.example.gptvoicevoxapplication.VoicevoxPlayer;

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
    private static final String TAG = "MainActivity";

    private EditText inputText;
    private Button sendButton;
    private Button voiceInputButton;
    private Button restartButton;
    private TextView responseText;
    private TextView usedWordsText;
    private ScrollView historyScrollView;
    private final OkHttpClient aiClient = new OkHttpClient();

    private static final String API_KEY = "1alOrQMaL7bNFoaGRfTPU0Pk3vVIYF2p2gePxlkywVCNWPAMcnmjJQQJ99BJACYeBjFXJ3w3AAABACOGwjUi";
    private static final String URL = "https://aoai-solab202510.openai.azure.com/openai/responses?api-version=2025-04-01-preview";
    private static final String ENDPOINT = "https://aoai-solab202510.openai.azure.com/";
    private static final String DEPLOYMENT_ID = "gpt-6-luna";

    private VoicevoxPlayer voicevoxPlayer;

    private final StringBuilder gameHistory = new StringBuilder();
    private final List<String> usedWords = new ArrayList<>();
    private boolean isGameOver = false;
    private int invalidPointerCount = 0;
    private int userErrorCount = 0;

    private ActivityResultLauncher<Intent> speechRecognizerLauncher;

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
        voiceInputButton = findViewById(R.id.voiceInputButton);
        restartButton = findViewById(R.id.restartButton);
        responseText = findViewById(R.id.responseText);
        usedWordsText = findViewById(R.id.usedWordsText);
        historyScrollView = findViewById(R.id.historyScrollView);

        // 音声認識（RecognizerIntent）のランチャー登録
        speechRecognizerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                        ArrayList<String> matches = result.getData().getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                        if (matches != null && !matches.isEmpty()) {
                            String spokenText = matches.get(0);
                            inputText.setText(spokenText);
                            processUserInput(spokenText);
                        }
                    }
                }
        );

        // 「🎤 音声」ボタンのクリック処理
        voiceInputButton.setOnClickListener(v -> startVoiceInput());

        // 「もう一度あそぶ」ボタンのクリック処理
        restartButton.setOnClickListener(v -> startNewGame());

        // 送信ボタンのクリック処理
        sendButton.setOnClickListener(v -> {
            String userInput = inputText.getText().toString().trim();
            processUserInput(userInput);
        });

        voicevoxPlayer = new VoicevoxPlayer();
        updateUsedWordsDisplay();
    }

    private void startVoiceInput() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP");
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "単語を話してください（例：りんご）");
        try {
            speechRecognizerLauncher.launch(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "音声入力機能が利用できません", Toast.LENGTH_SHORT).show();
        }
    }

    private void processUserInput(String userInput) {
        if (userInput == null || userInput.isEmpty()) return;

        // 1. 勝敗決定後の処理：「もう一度」ボタンまたは「もう一度」入力でリスタート
        if (isGameOver) {
            if (isRestartCommand(userInput)) {
                startNewGame();
            } else {
                gameHistory.append("【システム】 勝敗が決まっています。『もう一度あそぶ』ボタンを押すか、『もう一度』と入力して新しいゲームを開始してください。\n\n");
                responseText.setText(gameHistory.toString());
                scrollToBottom();
                inputText.setText("");
            }
            return;
        }

        // 2. 試合中にリセット要求コマンドが入力された場合
        if (isRestartCommand(userInput)) {
            startNewGame();
            return;
        }

        // 3. ユーザーからの直接敗北宣言（「あなたの負け」等）のチェック
        if (isDeclareAiLoss(userInput)) {
            isGameOver = true;
            invalidPointerCount = 0;
            userErrorCount = 0;
            updateUsedWordsDisplay();
            gameHistory.append("【あなた】 ").append(userInput).append("\n\n");
            responseText.setText(gameHistory.toString() + "【AI】 考え中…");
            scrollToBottom();
            sendMessageForAiLoss(userInput);
            inputText.setText("");
            return;
        }

        // 4. 「しりとりになってないよ」等の指摘判定
        if (isInvalidShiritoriPointer(userInput)) {
            invalidPointerCount++;
            if (invalidPointerCount >= 2) {
                // 2回目の指摘 -> AIの敗北確定！
                isGameOver = true;
                invalidPointerCount = 0;
                userErrorCount = 0;
                updateUsedWordsDisplay();
                gameHistory.append("【あなた】 ").append(userInput).append("\n\n");
                responseText.setText(gameHistory.toString() + "【AI】 考え中…");
                scrollToBottom();
                sendMessageForAiLoss("しりとりエラー指摘（2回目）: " + userInput);
                inputText.setText("");
                return;
            } else {
                // 1回目の指摘 -> 直前のAIの誤った単語を取り除き、AIに単語を言い直してもらう
                if (!usedWords.isEmpty()) {
                    usedWords.remove(usedWords.size() - 1);
                }
                updateUsedWordsDisplay();
                gameHistory.append("【あなた】 ").append(userInput).append("\n\n");
                responseText.setText(gameHistory.toString() + "【AI】 考え中…");
                scrollToBottom();

                List<String> previousWords = new ArrayList<>(usedWords);
                sendMessageForRetry(userInput, previousWords);
                inputText.setText("");
                return;
            }
        }

        // 5. 通常の試合中処理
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

    private void startNewGame() {
        usedWords.clear();
        invalidPointerCount = 0;
        userErrorCount = 0;
        isGameOver = false;
        restartButton.setVisibility(View.GONE);
        updateUsedWordsDisplay();
        gameHistory.append("【システム】 新しいゲームを開始します！最初の単語を入力してください。\n\n");
        responseText.setText(gameHistory.toString());
        scrollToBottom();
        inputText.setText("");
    }

    private void updateUsedWordsDisplay() {
        if (usedWords.isEmpty()) {
            usedWordsText.setText(isGameOver ? "（ゲーム終了：『もう一度あそぶ』ボタンでリセット）" : "（まだ単語はありません）");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < usedWords.size(); i++) {
                if (i > 0) {
                    sb.append(" → ");
                }
                sb.append(usedWords.get(i));
            }
            if (isGameOver) {
                sb.append(" [勝敗決定：『もう一度あそぶ』ボタンでリセット]");
            }
            usedWordsText.setText(sb.toString());
        }

        if (isGameOver) {
            restartButton.setVisibility(View.VISIBLE);
        } else {
            restartButton.setVisibility(View.GONE);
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

    private static boolean isInvalidShiritoriPointer(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.contains("しりとりになってない") || t.contains("しりとりになってへん")
                || t.contains("間違ってる") || t.contains("ちがうよ") || t.contains("違うよ")
                || t.contains("繋がってない") || t.contains("つながってない");
    }

    private static boolean isDeclareAiLoss(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.contains("あなたの負け") || t.contains("AIの負け") || t.contains("きみの負け")
                || t.contains("君の負け") || t.contains("おまえの負け") || t.contains("お前の負け");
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
        // しりとりが長く続くほどAIが「ん」で自爆する確率の動的計算（控えめな確率設定）
        int totalWords = usedWords.size();
        // 基本2%から始まり、登場した単語数1つにつき2%ずつ上昇（上限35%）
        int selfDestructChance = Math.min(35, 2 + (totalWords * 2));
        boolean forceSelfDestruct = (Math.random() * 100) < selfDestructChance;

        String selfDestructInstruction;
        if (forceSelfDestruct) {
            selfDestructInstruction = "【AI自爆指示】ラリーが長く続き、自爆判定（確率" + selfDestructChance + "%）が発動しました。ユーザーの今回の入力『" + message + "』の最後の文字から始まり、かつ語尾が『ん』で終わる「実在する自然な名詞」（例：『ご』→『ごはん』、『リ』→『リボン』、『ト』→『トランプ』等）を自然に出してください。無関係な単語を無理やり言うのではなく、必ず前の文字に繋がる自然な名詞を出した上で、「あっ、『ん』がついてしまいました！私の負けです！『もう一度あそぶ』ボタンを押して新しいゲームを始めてください」と宣言し、負けを認めてください。";
        } else {
            selfDestructInstruction = "【通常進行指示】語尾が「ん」で終わらない自然な名詞を出してしりとりを続けてください。";
        }

        String errorRuleInstruction;
        if (userErrorCount == 0) {
            errorRuleInstruction = "【ユーザーの文字違い（しりとり不成立）の判定ルール】\n"
                    + "ユーザーの今回の入力『" + message + "』の先頭の文字（音）が、前回の単語の末尾の文字（音）と繋がっていない（間違っている）場合のみ、返答の先頭に [WARN1] と付けてエラーを指摘し、正しい文字から始まる単語の再入力を指示してください。（例: 「[WARN1] 『トマト』は『ま』から始まっていません！1回目の間違いです！『ま』から始まる単語を入力してください！」）。\n"
                    + "※正しく繋がっている場合は [WARN1] は絶対につけず通常通りしりとりを続けてください。";
        } else {
            errorRuleInstruction = "【ユーザーの文字違い（しりとり不成立）の判定ルール】\n"
                    + "ユーザーはすでに過去に1回間違えています。今回の入力『" + message + "』の先頭の文字（音）が、前回の単語の末尾の文字（音）と繋がっていない（間違っている）場合のみ、返答の先頭に [WARN2] と付けて「2回目の間違いなのであなたの負けです」と宣言してゲームセットにしてください。（例: 「[WARN2] 『パセリ』も『ま』から始まっていません！2回目の間違いなのであなたの負けです！」）。\n"
                    + "※正しく繋がっている場合は [WARN2] は絶対につけず通常通りしりとりを続けてください。";
        }

        String instructions = "あなたはユーザーとしりとり対戦をするAIです。\n"
                + "【しりとりルール】\n"
                + "1. ユーザーが出した単語（漢字・ひらがな・カタカナ・伸ばし棒・濁点等を含む）の正しい読みを判定し、最後の文字から始まる名詞を返答してください。\n"
                + "   ・【ひらがな・カタカナの一致】ひらがなとカタカナの表記（例：『ま』と『マ』、『ご』と『ゴ』等）は全く同じ文字（音）として正確に一致判定してください。\n"
                + "2. " + errorRuleInstruction + "\n"
                + "3. 【不適切な入力・適当な文字列・非実在語への対処ルール】ユーザーの入力『" + message + "』が、意味のない適当な文字列（例：「asdfghjkl」「あいうえお」「12345」「っっっ」など）、実在しない単語、あるいは名詞ではない言葉の場合：\n"
                + "   返答の先頭に [BADWORD] と付けて、「[BADWORD] 『" + message + "』は実在する正しい単語ではありません！正しい単語（名詞）を入力してください！」と指摘し、もう一度入力を指示してください。\n"
                + "4. 【伸ばし棒『ー』のルール】単語の末尾が伸ばし棒『ー』で終わる場合（例：『マンゴー』『タクシー』『コーヒー』）、伸ばし棒の「直前」の文字（『ゴ』『シ』『ヒ』）から始まる名詞を出してください。\n"
                + "5. 【小文字のルール】単語の末尾が小文字（ぁ, ぃ, ぅ, ぇ, ぉ, ゃ, ゅ, ょ, っ, ゎ 等）で終わる場合（例：『ラッキョウ』『キャッチ』）、それを大文字に変換した文字（『ヨ』『チ』）から始まる名詞を出してください。\n"
                + "6. 【濁点・半濁点のルール】濁点・半濁点付きの文字で終わる場合（例：『りんご』→『ご』、『ルビー』→『ビ』）、その濁点・半濁点付きの文字から始まる名詞を出してください。\n"
                + "7. 【重複禁止ルール】これまでのターンで使用された過去の単語リスト: " + previousWords.toString() + "。ユーザーの今回の入力は『" + message + "』です。"
                + "ユーザーの今回の入力『" + message + "』が過去の単語リスト " + previousWords.toString() + " に含まれている場合、またはあなたが過去の単語リストにある単語を出してしまう場合は敗北を宣言し、『もう一度あそぶ』ボタンを押すよう案内してください。\n"
                + "ユーザーの今回の入力『" + message + "』が過去の単語リスト " + previousWords.toString() + " に含まれている場合はユーザーの敗北を伝え、あなたが過去の単語リストにある単語を出してしまう場合は敗北を宣言し、『もう一度』と入力するよう案内してください。\n"

                + "8. 【勝敗・「ん」・降参のルール】語尾が「ん」で終わる単語が出た場合、または相手が「降参です」「負けました」「参った」と言った場合は勝敗を宣言してゲームを終了し、『もう一度あそぶ』ボタンを押すと新しいゲームが始まると伝えてください。\n"
                + "9. " + selfDestructInstruction + "\n"
                + "10. 返答フォーマット：「『単語名』！次は『〇』から始まる言葉です！」のように、あなたが出した単語と次に繋げる文字を『』付きで分かりやすく提示してください。「〜のだ」「〜なのだ」といった語尾は絶対に使用しないでください。";

        sendToApi(message, instructions);
    }

    private void sendMessageForRetry(String message, List<String> previousWords) {
        String instructions = "あなたはユーザーとしりとり対戦をするAIです。\n"
                + "【しりとり訂正指示】\n"
                + "ユーザーから『しりとりになってないよ』と指摘を受けました（1回目の指摘）。"
                + "直前のユーザーの単語の最後の文字から始まる、正しい実在する名詞をもう一度言い直してください。\n"
                + "これまでの単語リスト: " + previousWords.toString() + "。ここに含まれる単語は使用しないでください。\n"
                + "返答フォーマット：「『単語名』！失礼しました、次は『〇』から始まる言葉です！」のように提示してください。";

        sendToApi(message, instructions);
    }

    private void sendMessageForAiLoss(String message) {
        String instructions = "あなたはユーザーとしりとり対戦をするAIです。\n"
                + "【敗北宣言指示】\n"
                + "ユーザーから『あなたの負け』と宣言されました（または2回目のしりとりエラー指摘）。"
                + "素直に敗北を認め、「申し訳ありません、しりとりが正しくできませんでした。私の負けです！『もう一度あそぶ』ボタンを押すと新しいゲームが始まります」と返答し、負けを宣言してください。";

        sendToApi(message, instructions);
    }

    private void sendToApi(String message, String instructions) {
        JSONObject jsonBody = new JSONObject();
        try {
            jsonBody.put("model", DEPLOYMENT_ID);
            jsonBody.put("instructions", instructions);
            jsonBody.put("input", message);
            Log.d(TAG, "LLM へ送信: " + jsonBody);
        } catch (JSONException e) {
            Log.e(TAG, "リクエスト JSON の作成に失敗", e);
            gameHistory.append("【システム】 リクエストの作成に失敗しました\n\n");
            responseText.setText(gameHistory.toString());
            scrollToBottom();
            return;
        }

        RequestBody body = RequestBody.create(jsonBody.toString(), MediaType.parse("application/json"));

        Request request = new Request.Builder()
                .url(URL)
                .addHeader("Content-Type", "application/json")
                .addHeader("api-key", API_KEY)
                .post(body)
                .build();

        aiClient.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(Call call, IOException e) {
                Log.e(TAG, "LLM 通信に失敗", e);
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

                        // エラー応答タグの厳格判定
                        boolean isUserFirstErrorWarning = content.contains("[WARN1]");
                        boolean isUserSecondErrorWarning = content.contains("[WARN2]");
                        boolean isInvalidInputWarning = content.contains("[BADWORD]");

                        // 表示用テキストからはエラータグを除去
                        String cleanContent = content.replace("[WARN1]", "")
                                .replace("[WARN2]", "")
                                .replace("[BADWORD]", "")
                                .trim();

                        if (isUserFirstErrorWarning) {
                            userErrorCount = 1;
                            if (!usedWords.isEmpty()) {
                                usedWords.remove(usedWords.size() - 1);
                            }
                        } else if (isInvalidInputWarning) {
                            if (!usedWords.isEmpty()) {
                                usedWords.remove(usedWords.size() - 1);
                            }
                        } else if (isUserSecondErrorWarning || endsWithN(extractedWord) || usedWords.contains(extractedWord) || cleanContent.contains("あなたの負け") || cleanContent.contains("負け") || cleanContent.contains("勝ち") || cleanContent.contains("降参") || cleanContent.contains("ゲーム終了")) {
                            isGameOver = true;
                            userErrorCount = 0;
                        } else if (!extractedWord.isEmpty()) {
                            userErrorCount = 0;
                            usedWords.add(extractedWord);
                        }

                        final String displayContent = cleanContent;
                        runOnUiThread(() -> {
                            updateUsedWordsDisplay();
                            gameHistory.append("【AI】 ").append(displayContent).append("\n\n");
                            responseText.setText(gameHistory.toString());
                            scrollToBottom();

                            int speakerId = 1;
                            voicevoxPlayer.synthesizeAndPlay(displayContent, speakerId, new VoicevoxPlayer.VoicevoxCallback() {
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
                        Log.e(TAG, "レスポンス解析に失敗: " + responseBody, e);
                        runOnUiThread(() -> {
                            gameHistory.append("【システム】 JSONの解析に失敗しました\n\n");
                            responseText.setText(gameHistory.toString());
                            scrollToBottom();
                        });
                    }
                } else {
                    String errorBody = response.body() != null ? response.body().string() : "";
                    Log.e(TAG, "APIエラー: " + response.code() + " " + errorBody);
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