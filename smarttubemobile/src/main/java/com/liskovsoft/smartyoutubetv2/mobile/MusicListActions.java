package com.liskovsoft.smartyoutubetv2.mobile;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.liskovsoft.mediaserviceinterfaces.data.MediaItem;
import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.sharedutils.rx.RxHelper;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.SimpleMediaItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.youtubeapi.service.YouTubeMediaItemService;
import com.liskovsoft.youtubeapi.service.YouTubeSignInService;

import io.reactivex.Observable;

/**
 * Acciones sobre las listas propias de YouTube desde la sección Música: crear, renombrar, borrar y quitar una canción.
 * Llama directo a los Observe del servicio (los mismos que usa common) y avisa con un Toast corto si algo falla.
 * Los Observe ya vuelven al hilo principal, así que los callbacks pueden tocar la interfaz.
 */
final class MusicListActions {
    private MusicListActions() {
    }

    /** Pide el nombre y crea la lista. Sin sesión solo avisa. onDone corre al terminar bien. */
    static void create(Context context, Runnable onDone) {
        if (!YouTubeSignInService.instance().isSigned()) {
            MessageHelpers.showMessage(context, R.string.mobile_list_signin_needed);
            return;
        }
        askName(context, R.string.mobile_list_name_title, null, R.string.mobile_list_create, name -> {
            // Sin video: la API crea la lista vacía (la privacidad la decide el servicio, no hay parámetro)
            Observable<Void> action = YouTubeMediaItemService.instance().createPlaylistObserve(name, (MediaItem) null);
            run(context, action, onDone);
        });
    }

    /** «Nueva lista» desde una canción: el campo trae su título y la lista nace con esa canción. */
    static void createWithSong(Context context, Video song, Runnable onDone) {
        if (!YouTubeSignInService.instance().isSigned()) {
            MessageHelpers.showMessage(context, R.string.mobile_list_signin_needed);
            return;
        }
        askName(context, R.string.mobile_list_name_title, song.getTitle() != null ? song.getTitle().toString() : null,
                R.string.mobile_list_create, name -> {
                    MediaItem item = song.mediaItem != null ? song.mediaItem : SimpleMediaItem.from(song);
                    run(context, YouTubeMediaItemService.instance().createPlaylistObserve(name, item), onDone);
                });
    }

    static void rename(Context context, String playlistId, String currentTitle, Runnable onDone) {
        rename(context, playlistId, currentTitle, name -> {
            if (onDone != null) {
                onDone.run();
            }
        });
    }

    interface OnRenamed {
        void onRenamed(String newName);
    }

    /** Cambia el nombre; onRenamed recibe el nombre nuevo al confirmar el servidor. */
    static void rename(Context context, String playlistId, String currentTitle, OnRenamed onRenamed) {
        askName(context, R.string.mobile_list_rename_title, currentTitle, R.string.mobile_list_save, name -> {
            if (name.equals(currentTitle)) {
                return;
            }
            run(context, YouTubeMediaItemService.instance().renamePlaylistObserve(playlistId, name), () -> onRenamed.onRenamed(name));
        });
    }

    static void delete(Context context, String playlistId, String title, Runnable onDone) {
        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(context.getString(R.string.mobile_list_delete_confirm, title))
                .setPositiveButton(R.string.mobile_list_delete, (d, w) ->
                        run(context, YouTubeMediaItemService.instance().removePlaylistObserve(playlistId), onDone))
                .setNegativeButton(R.string.mobile_menu_cancel, null)
                .show();
    }

    static void removeSong(Context context, String playlistId, String videoId, Runnable onDone) {
        run(context, YouTubeMediaItemService.instance().removeFromPlaylistObserve(playlistId, videoId), onDone);
    }

    private static void run(Context context, Observable<Void> action, Runnable onDone) {
        RxHelper.execute(action,
                error -> MessageHelpers.showMessage(context,
                        error != null && error.getLocalizedMessage() != null ? error.getLocalizedMessage()
                                : context.getString(R.string.mobile_list_error)),
                () -> {
                    if (onDone != null) {
                        onDone.run();
                    }
                });
    }

    private interface OnName {
        void onName(String name);
    }

    /**
     * Pantalla completa oscura: título, campo grande centrado (con el texto inicial ya seleccionado), teclado abierto y dos
     * botones grandes lado a lado, «Cancelar» (contorno) y el de aceptar (relleno). No hace nada si el nombre queda en blanco.
     */
    private static void askName(Context context, int titleRes, String initial, int okRes, OnName onName) {
        final Dialog dialog = new Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);

        final LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        final int pad = MusicSheet.dp(context, 24);
        box.setPadding(pad, 0, pad, 0);

        final TextView title = new TextView(context);
        title.setText(titleRes);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        box.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText edit = new EditText(context);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setMaxLines(3);
        edit.setHint(R.string.mobile_list_name_hint);
        edit.setHintTextColor(0xFF777777);
        edit.setTextColor(Color.WHITE);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        edit.setTypeface(edit.getTypeface(), android.graphics.Typeface.BOLD);
        edit.setGravity(Gravity.CENTER);
        edit.setBackground(null);
        edit.setPadding(0, MusicSheet.dp(context, 8), 0, MusicSheet.dp(context, 8));
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = MusicSheet.dp(context, 32);
        box.addView(edit, ep);

        final View line = new View(context);
        line.setBackgroundColor(0xFFFF5252);
        box.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, MusicSheet.dp(context, 2)));

        final LinearLayout buttons = new LinearLayout(context);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = MusicSheet.dp(context, 40);
        box.addView(buttons, bp);

        final TextView cancel = bigButton(context, R.string.mobile_menu_cancel, Color.WHITE, 0, Color.WHITE);
        cancel.setOnClickListener(v -> dialog.dismiss());
        final TextView ok = bigButton(context, okRes, Color.BLACK, Color.WHITE, 0);
        ok.setOnClickListener(v -> {
            String name = edit.getText().toString().trim();
            if (name.isEmpty()) {
                return;
            }
            dialog.dismiss();
            onName.onName(name);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, MusicSheet.dp(context, 56), 1f);
        lp.setMarginEnd(MusicSheet.dp(context, 8));
        buttons.addView(cancel, lp);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, MusicSheet.dp(context, 56), 1f);
        rp.setMarginStart(MusicSheet.dp(context, 8));
        buttons.addView(ok, rp);

        // Centrado en lo que deja libre el teclado (adjustResize)
        final FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(context.getResources().getColor(R.color.nav_bg));
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setContentView(root);

        if (initial != null) {
            edit.setText(initial);
            edit.selectAll();
        }
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(context.getResources().getColor(R.color.nav_bg)));
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
        dialog.show();
        edit.requestFocus();
        // Algunos teclados no abren solos con STATE_ALWAYS_VISIBLE si el campo toma el foco tarde
        edit.post(() -> {
            InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    /** Botón grande con texto centrado: relleno (fill != 0) o contorno (stroke != 0). */
    private static TextView bigButton(Context context, int text, int textColor, int fill, int stroke) {
        TextView b = new TextView(context);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setBackground(SongMenuSheet.shape(context, fill, stroke, 28));
        return b;
    }
}
