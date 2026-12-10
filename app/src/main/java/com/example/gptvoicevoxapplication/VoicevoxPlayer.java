package com.example.gptvoicevoxapplication;

import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * VOICEVOX でテキストを音声合成し、そのまま再生するヘルパークラス。
 *
 * VOICEVOX Engine への呼び出しは本来 HTTP 2 回かかる（公式ドキュメント参照）：
 *
 *   1. POST /audio_query?text=...&speaker=...  →  音声合成用のクエリ（JSON）を得る
 *   2. POST /synthesis?speaker=...             →  1 の JSON を body に渡し WAV を得る
 *
 * このクラスではさらに、プロキシ経由の認証（X-API-Key ヘッダー）と
 * スレッド制御を面倒見てくれる。使い方はとても簡単：
 *
 *   VoicevoxPlayer player = new VoicevoxPlayer();
 *   player.synthesizeAndPlay("こんにちは", 1, null);  // 1 は話者 ID（四国めたん）
 *   // Activity 破棄時に必ず player.release(); を呼ぶこと
 *
 * 内部のスレッド構成（ここが Android 学習のポイント）：
 * - 合成リクエストはバックグラウンドスレッド（executor）で実行
 * - MediaPlayer の操作はメインスレッド（mainHandler.post）で実行
 * - 画面破棄後に遅れて届いた結果は released フラグで無視する
 */
public class VoicevoxPlayer {

    private static final String TAG = "VoicevoxPlayer";

    /** VOICEVOX Engine（プロキシ）へのベース URL。local.properties に設定する */
    private static final String BASE_URL = BuildConfig.VOICEVOX_BASE_URL;

    /** プロキシの認証キー。local.properties に設定する */
    private static final String VOICEVOX_API_KEY = BuildConfig.VOICEVOX_API_KEY;

    private final OkHttpClient client;
    private MediaPlayer mediaPlayer;
    private final ExecutorService executor;
    private final Handler mainHandler;

    /**
     * release() 済みフラグ。
     * Activity 破棄後に遅れて届いたネットワーク結果が null の MediaPlayer を
     * 触りに来るのを防ぐ（NullPointerException の対策）。
     * 別スレッドから参照されるので volatile が必須。
     */
    private volatile boolean released = false;

    public VoicevoxPlayer() {
        this.client = new OkHttpClient();
        this.mediaPlayer = new MediaPlayer();
        this.executor = Executors.newSingleThreadExecutor();
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    /** 呼び出し側がコールバックを省略したときに使う標準のログ出力 */
    private final VoicevoxCallback defaultCallback = new VoicevoxCallback() {
        @Override
        public void onSuccess() {
            Log.d(TAG, "再生が開始されました");
        }

        @Override
        public void onPlayComplete() {
            Log.d(TAG, "再生が完了しました");
        }

        @Override
        public void onFailure(String error) {
            Log.e(TAG, "エラーが発生しました: " + error);
        }
    };

    /**
     * 音声合成＋再生を開始する（非同期・即戻る）。
     *
     * @param text      読み上げたいテキスト（日本語可・改行やスペースも含めて OK）
     * @param speakerId VOICEVOX の話者 ID（例: 1 = 四国めたん、2 = ずんだもん）
     * @param callback  再生状態の通知を受け取りたいときは渡す。不要なら null
     */
    public void synthesizeAndPlay(String text, int speakerId, VoicevoxCallback callback) {
        // コールバックが指定されていない場合はデフォルト（ログ出力のみ）を使用
        VoicevoxCallback actualCallback = callback != null ? callback : defaultCallback;

        // すでに破棄済みなら何もしない（画面を閉じた直後に送信された場合など）
        if (released || executor.isShutdown()) {
            Log.w(TAG, "release() 済みのため synthesizeAndPlay をスキップします");
            return;
        }

        // ネット通信はメインスレッドでやってはいけないのでバックグラウンドへ逃がす
        executor.execute(() -> {
            try {
                if (released) {
                    return;
                }

                // 1. 音声合成用のクエリ（JSON）を取得
                Log.d(TAG, "Step 1: audio_query");
                String queryJson = createAudioQuery(text, speakerId);
                if (queryJson == null) {
                    handleError(actualCallback, "Failed to create audio query");
                    return;
                }

                // 2. WAV 音声を合成
                Log.d(TAG, "Step 2: synthesis");
                byte[] audioData = synthesize(queryJson, speakerId);
                if (audioData == null) {
                    handleError(actualCallback, "Failed to synthesize audio");
                    return;
                }

                // 3. MediaPlayer の操作はメインスレッドで行う必要がある
                Log.d(TAG, "Play audio");
                mainHandler.post(() -> playAudioData(audioData, actualCallback));
            } catch (Exception e) {
                Log.e(TAG, "Error during synthesis", e);
                handleError(actualCallback, "音声合成に失敗しました: " + e.getMessage());
            }
        });
    }

    /** エラー通知をメインスレッドに移動してからコールバックする */
    private void handleError(VoicevoxCallback callback, String message) {
        mainHandler.post(() -> callback.onFailure(message));
    }

    /**
     * WAV バイト列を MediaPlayer で再生する。必ずメインスレッドから呼ぶこと。
     * ファイルに書き出さず、メモリ上のバイト列を直接 MediaDataSource 経由で渡している。
     */
    private void playAudioData(byte[] audioData, VoicevoxCallback callback) {
        // Activity 破棄後に遅延したコールバックが飛んできた場合は何もしない
        if (released || mediaPlayer == null) {
            Log.w(TAG, "release() 済みのため再生をスキップします");
            return;
        }
        try {
            // 前回の再生が残っていれば止めて初期化
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.stop();
            }
            mediaPlayer.reset();

            // バイト列を直接ソースとしてセット（ファイル不要）
            mediaPlayer.setDataSource(new ByteArrayMediaDataSource(audioData));

            // 非同期で準備 → 準備完了したら start() する
            //（prepare() 同期版だとメインスレッドが固まるので prepareAsync を使う）
            mediaPlayer.prepareAsync();

            mediaPlayer.setOnPreparedListener(mp -> {
                mp.start();
                callback.onSuccess();
            });

            mediaPlayer.setOnCompletionListener(mp -> callback.onPlayComplete());

            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                callback.onFailure("再生中にエラーが発生しました");
                return true; // true = このエラーは処理済みだと MediaPlayer に伝える
            });

        } catch (Exception e) {
            Log.e(TAG, "Error playing audio", e);
            callback.onFailure("音声の再生準備に失敗しました");
        }
    }

    /**
     * VOICEVOX の /audio_query エンドポイントを呼び、音声合成用クエリ（JSON 文字列）を得る。
     *
     * 注意：テキストをクエリパラメータに直接入れると、改行・スペース・日本語などで
     * URL が壊れる。URLEncoder.encode() で必ずパーセントエンコードすること。
     */
    private String createAudioQuery(String text, int speakerId) throws IOException {
        String encodedText = URLEncoder.encode(text, StandardCharsets.UTF_8.name());
        String url = BASE_URL + "/audio_query?text=" + encodedText + "&speaker=" + speakerId;

        Request request = new Request.Builder()
                .url(url)
                .addHeader("X-API-Key", VOICEVOX_API_KEY) // プロキシの認証ヘッダー
                .post(RequestBody.create(MediaType.parse("application/json"), ""))
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                return null;
            }
            return response.body().string();
        }
    }

    /**
     * VOICEVOX の /synthesis エンドポイントを呼び、WAV 音声のバイト列を得る。
     * body には createAudioQuery() で得たクエリ JSON をそのまま入れる。
     */
    private byte[] synthesize(String queryJson, int speakerId) throws IOException {
        String url = BASE_URL + "/synthesis?speaker=" + speakerId;

        RequestBody requestBody = RequestBody.create(
                MediaType.parse("application/json"),
                queryJson
        );

        Request request = new Request.Builder()
                .url(url)
                .addHeader("X-API-Key", VOICEVOX_API_KEY) // プロキシの認証ヘッダー
                .post(requestBody)
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                return null;
            }
            return response.body().bytes();
        }
    }

    /**
     * 全リソースを解放する。Activity.onDestroy() など、
     * このオブジェクトを二度と使わなくなるところで必ず呼ぶこと。
     * 呼び出し後は synthesizeAndPlay() を呼んでも安全に無視される。
     */
    public void release() {
        if (released) {
            return; // 二重解放ガード
        }
        released = true;
        executor.shutdown();
        mainHandler.removeCallbacksAndMessages(null); // 再生待ちの予約も取り消す
        if (mediaPlayer != null) {
            mediaPlayer.release();
            mediaPlayer = null;
        }
    }

    /** 再生中の音声を停止する（オブジェクト自体は使える状態のままにする） */
    public void stop() {
        if (!released && mediaPlayer != null && mediaPlayer.isPlaying()) {
            mediaPlayer.stop();
        }
    }

    /** 再生の節目で呼び出し側に通知するためのコールバック */
    public interface VoicevoxCallback {
        void onSuccess();        // 再生開始時
        void onPlayComplete();   // 再生完了時
        void onFailure(String error);
    }

    /**
     * メモリ上の WAV バイト列を MediaPlayer に渡すためのアダプター。
     * VOICEVOX は WAV のバイト列を返すだけでファイルにしてくれないので、
     * バイト列を「ファイルのように」見せるためにこのクラスが必要になる。
     */
    private static class ByteArrayMediaDataSource extends MediaDataSource {
        private byte[] data;

        ByteArrayMediaDataSource(byte[] data) {
            this.data = data;
        }

        @Override
        public int readAt(long position, byte[] buffer, int offset, int size) {
            if (position >= data.length) {
                return -1; // 末尾に達した
            }
            int remaining = (int) (data.length - position);
            int copyLength = Math.min(size, remaining);
            System.arraycopy(data, (int) position, buffer, offset, copyLength);
            return copyLength;
        }

        @Override
        public long getSize() {
            return data.length;
        }

        @Override
        public void close() {
            data = null; // GC されやすくする
        }
    }
}
