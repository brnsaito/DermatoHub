package br.com.saitovet.dermatohub.transcription;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;

import org.opentranscribe.api.ErrorType;
import org.opentranscribe.api.ITranscriptionCallback;
import org.opentranscribe.api.ITranscriptionService;
import org.opentranscribe.api.ITranscriptionSession;
import org.opentranscribe.api.TranscriberCapabilities;
import org.opentranscribe.api.TranscriptionError;
import org.opentranscribe.api.TranscriptionRequest;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One file request. Construct, start and cancel on the Android main thread. */
public final class OpenTranscribeClient implements ServiceConnection {
    public static final String ACTION = "org.opentranscribe.api.ITranscriptionService";
    private static final long CONNECTION_TIMEOUT_MS = 15_000;
    private final long idleTimeoutMillis;

    public interface Listener {
        void onReady(TranscriberCapabilities capabilities);
        void onSegment(long startMs, long endMs, String text);
        void onProgress(String text);
        void onResult(String text);
        void onFailure(String message);
    }

    public record Provider(ComponentName component, String label) {
        @Override public String toString() {
            return label + " (" + component.getPackageName() + ")";
        }
    }

    public static List<Provider> discover(Context context) {
        PackageManager packages = context.getPackageManager();
        List<Provider> providers = new ArrayList<>();
        for (var match : packages.queryIntentServices(new Intent(ACTION), 0)) {
            var service = match.serviceInfo;
            if (service.exported) {
                var component = new ComponentName(service.packageName, service.name);
                providers.add(new Provider(component, service.applicationInfo.loadLabel(packages).toString()));
            }
        }
        return providers;
    }

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable timeout = () -> fail("O transcritor parou de responder.");
    private Uri audio;
    private TranscriptionRequest request;
    private boolean bound;
    private boolean connected;
    private volatile boolean finished;
    // These are confined to the worker.
    private ParcelFileDescriptor descriptor;
    private ITranscriptionSession session;

    public OpenTranscribeClient(Context context, long idleTimeoutMillis, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.idleTimeoutMillis = idleTimeoutMillis;
    }

    public void start(Provider provider, Uri audio, String fileName, String mimeType, String language) {
        this.audio = audio;
        request = new TranscriptionRequest();
        request.fileName = fileName;
        request.mimeType = mimeType;
        request.languageHint = language;
        inspect(provider);
    }

    public void inspect(Provider provider) {
        try {
            Intent intent = new Intent(ACTION).setComponent(provider.component());
            bound = context.bindService(intent, this, Context.BIND_AUTO_CREATE);
            if (bound) resetTimeout(CONNECTION_TIMEOUT_MS);
            else fail("Não foi possível conectar ao transcritor escolhido.");
        } catch (SecurityException error) {
            fail("O transcritor escolhido recusou a conexão.");
        }
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        if (finished || connected) return;
        connected = true;
        resetTimeout(CONNECTION_TIMEOUT_MS);
        worker.execute(() -> submit(ITranscriptionService.Stub.asInterface(binder)));
    }

    private void submit(ITranscriptionService service) {
        try {
            TranscriberCapabilities capabilities = service.getCapabilities();
            if (capabilities == null) {
                main.post(() -> fail("O serviço não oferece Open Transcribe compatível."));
                return;
            }
            if (finished) return;
            main.post(() -> {
                if (finished) return;
                if (request == null) finish(false);
                listener.onReady(capabilities);
            });
            if (request == null) return;
            if (capabilities.contractVersion < 1) {
                main.post(() -> fail("O serviço não oferece Open Transcribe compatível."));
                return;
            }
            if (!capabilities.modelReady) {
                main.post(() -> fail("Abra o transcritor escolhido e prepare o modelo de transcrição."));
                return;
            }
            if (finished) return;
            descriptor = context.getContentResolver().openFileDescriptor(audio, "r");
            if (descriptor == null) {
                main.post(() -> fail("Não foi possível abrir o áudio."));
                return;
            }
            if (finished) return;
            session = service.transcribe(descriptor, request, new Callback(capabilities.contractVersion));
            boolean accepted = session != null;
            main.post(() -> {
                if (finished) return;
                if (!accepted) fail("O transcritor recusou a solicitação. Tente novamente.");
                else resetTimeout(idleTimeoutMillis);
            });
        } catch (Exception error) {
            String operation = request == null ? "consultar o transcritor" : "enviar o áudio ao transcritor";
            main.post(() -> fail("Falha ao " + operation + " (" +
                    error.getClass().getSimpleName() + ")."));
        }
    }

    private final class Callback extends ITranscriptionCallback.Stub {
        private final int version;

        Callback(int version) {
            this.version = version;
        }

        @Override public boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            // Scrib v1/v2 assigned transaction 2 to errors. v3 moved errors to 3
            // when it inserted the segment callback. Keep the shipped AIDL intact.
            if (version < 3 && code == IBinder.FIRST_CALL_TRANSACTION + 2) {
                return super.onTransact(IBinder.FIRST_CALL_TRANSACTION + 3, data, reply, flags);
            }
            return super.onTransact(code, data, reply, flags);
        }

        @Override public void onTranscriptionProgress(String text) {
            main.post(() -> {
                if (finished) return;
                resetTimeout(idleTimeoutMillis);
                listener.onProgress(text);
            });
        }

        @Override public void onTranscriptionSegment(long startMs, long endMs, String text) {
            main.post(() -> {
                if (finished) return;
                resetTimeout(idleTimeoutMillis);
                listener.onSegment(startMs, endMs, text);
            });
        }

        @Override public void onTranscriptionResult(String text) {
            main.post(() -> {
                if (finished) return;
                finish(false);
                listener.onResult(text);
            });
        }

        @Override public void onTranscriptionError(TranscriptionError error) {
            main.post(() -> {
                if (finished) return;
                finish(false);
                listener.onFailure(describe(error));
            });
        }
    }

    private static String describe(TranscriptionError error) {
        if (error == null) return "O transcritor retornou um erro desconhecido.";
        return switch (error.type) {
            case ErrorType.MODEL_NOT_AVAILABLE -> "Prepare um modelo no aplicativo transcritor.";
            case ErrorType.DECODE_FAILED -> "O transcritor não conseguiu decodificar este áudio.";
            case ErrorType.UNSUPPORTED_LANGUAGE -> "O modelo selecionado não oferece este idioma.";
            case ErrorType.CANCELLED -> "Transcrição cancelada.";
            default -> error.message == null ? "Erro no transcritor." : error.message;
        };
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        fail("O transcritor foi desconectado.");
    }

    @Override public void onBindingDied(ComponentName name) {
        fail("A conexão com o transcritor foi encerrada.");
    }

    @Override public void onNullBinding(ComponentName name) {
        fail("O aplicativo escolhido não disponibilizou o serviço de transcrição.");
    }

    public void cancel() {
        if (!finished) finish(true);
    }

    private void fail(String message) {
        if (finished) return;
        finish(true);
        listener.onFailure(message);
    }

    private void resetTimeout(long delay) {
        main.removeCallbacks(timeout);
        main.postDelayed(timeout, delay);
    }

    private void finish(boolean cancel) {
        finished = true;
        main.removeCallbacks(timeout);
        worker.execute(() -> {
            try {
                if (cancel && session != null) session.cancel();
            } catch (Exception ignored) {
                // The service may already have died.
            } finally {
                if (descriptor != null) {
                    try {
                        descriptor.close();
                    } catch (IOException ignored) {
                        // The request has already ended.
                    }
                }
                main.post(() -> {
                    if (bound) {
                        context.unbindService(this);
                        bound = false;
                    }
                });
            }
        });
        worker.shutdown();
    }
}
