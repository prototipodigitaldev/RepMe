package com.liskovsoft.smartyoutubetv2.mobile;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.liskovsoft.mediaserviceinterfaces.data.CommentGroup;
import com.liskovsoft.mediaserviceinterfaces.data.CommentItem;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.ui.CommentsReceiver;

import java.util.ArrayList;
import java.util.List;

/**
 * Comentarios de un video (solo lectura) para el panel del reproductor y la hoja de las tarjetas.
 * Carga por tandas: al enlazar una fila cercana al final pide la siguiente (el flag mLoading evita pedidos duplicados).
 * El origen de los datos es un CommentsReceiver (hoja) o el propio panel, que llama a addGroup.
 */
class CommentsAdapter extends RecyclerView.Adapter<CommentsAdapter.Holder> {
    /** Cuántas filas antes del final se pide la tanda siguiente. */
    private static final int PREFETCH = 5;

    interface LoadMore {
        void onLoadMore(CommentGroup last);
    }

    private final List<CommentItem> mItems = new ArrayList<>();
    private final TextView mStatus;
    private LoadMore mLoadMore;
    private CommentGroup mLast;
    private boolean mLoading = true;

    /** @param status texto que muestra «Cargando…» o «No hay comentarios» mientras no hay filas (puede ser null) */
    CommentsAdapter(@Nullable TextView status) {
        mStatus = status;
        updateStatus();
    }

    void setLoadMore(LoadMore loadMore) {
        mLoadMore = loadMore;
    }

    /** Enlaza un receptor del módulo común (es el mismo que usa TV): pinta lo que llega y pide más con onLoadMore. */
    void attach(CommentsReceiver receiver, RecyclerView list) {
        receiver.setCallback(new CommentsReceiver.Callback() {
            @Override
            public void onCommentGroup(CommentGroup commentGroup) {
                list.post(() -> addGroup(commentGroup));
            }

            @Override
            public void onBackup(CommentsReceiver.Backup backup) {
                // Sin respaldo en móvil
            }

            @Override
            public void onSync(CommentItem commentItem) {
                // Sin me gusta en móvil
            }
        });
        setLoadMore(receiver::onLoadMore);
        receiver.onStart();
    }

    /** Vacía y vuelve al estado «cargando» (otro video o panel reabierto). */
    void reset() {
        int count = mItems.size();
        mItems.clear();
        mLast = null;
        mLoading = true;
        notifyItemRangeRemoved(0, count);
        updateStatus();
    }

    /** Llega una tanda (null o vacía si falló o no hay). Siempre en el hilo principal. */
    void addGroup(CommentGroup group) {
        mLoading = false;
        List<CommentItem> comments = group != null ? group.getComments() : null;

        if (comments != null && !comments.isEmpty()) {
            mLast = group;
            int start = mItems.size();
            for (CommentItem item : comments) {
                // isEmpty() del servicio significa «sin respuestas», no «sin texto»: no sirve de filtro.
                // El servicio trae a veces una fila vacía (sin autor ni texto) al inicio: se omite
                if (item != null && (item.getMessage() != null || item.getAuthorName() != null)) {
                    mItems.add(item);
                }
            }
            notifyItemRangeInserted(start, mItems.size() - start);
        } else {
            mLast = null; // sin más tandas
        }

        updateStatus();
    }

    private void updateStatus() {
        if (mStatus == null) {
            return;
        }

        if (!mItems.isEmpty()) {
            mStatus.setVisibility(View.GONE);
        } else {
            mStatus.setText(mLoading ? R.string.comments_loading : R.string.comments_empty);
            mStatus.setVisibility(View.VISIBLE);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_comment, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        CommentItem item = mItems.get(position);

        String author = item.getAuthorName();
        String date = item.getPublishedDate();
        author = author != null ? author.trim() : "";
        holder.header.setText(date != null && !date.isEmpty() ? author + " · " + date : author);

        String message = item.getMessage();
        holder.text.setText(message != null ? message.trim() : "");

        String likes = item.getLikeCount();
        boolean hasLikes = likes != null && !likes.isEmpty() && !"0".equals(likes);
        holder.likeIcon.setVisibility(hasLikes ? View.VISIBLE : View.GONE);
        holder.likes.setVisibility(hasLikes ? View.VISIBLE : View.GONE);
        holder.likes.setText(likes);

        String replies = item.getReplyCount();
        boolean hasReplies = replies != null && !replies.isEmpty() && !"0".equals(replies);
        holder.replies.setVisibility(hasReplies ? View.VISIBLE : View.GONE);
        if (hasReplies) {
            holder.replies.setText(replies); // ya viene como «3 replies» del servicio
        }
        holder.meta.setVisibility(hasLikes || hasReplies ? View.VISIBLE : View.GONE);

        String photo = item.getAuthorPhoto();
        if (photo == null || photo.isEmpty()) {
            Glide.with(holder.avatar).clear(holder.avatar);
            holder.avatar.setImageDrawable(null);
        } else {
            int px = Math.round(36 * holder.itemView.getResources().getDisplayMetrics().density);
            Glide.with(holder.avatar)
                    .load(photo)
                    .override(px, px)
                    .circleCrop()
                    .placeholder(R.drawable.bg_chat_avatar)
                    .into(holder.avatar);
        }

        // Cerca del final: pide la tanda siguiente una sola vez hasta que llegue
        if (!mLoading && mLast != null && mLast.getNextCommentsKey() != null && mLoadMore != null
                && position >= mItems.size() - PREFETCH) {
            mLoading = true;
            CommentGroup last = mLast;
            // Fuera del bind: el pedido puede notificar al adaptador y no se puede dentro de un layout
            holder.itemView.post(() -> {
                if (mLoadMore != null) {
                    mLoadMore.onLoadMore(last);
                }
            });
        }
    }

    @Override
    public void onViewRecycled(@NonNull Holder holder) {
        Glide.with(holder.avatar).clear(holder.avatar);
    }

    @Override
    public int getItemCount() {
        return mItems.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView avatar;
        final TextView header;
        final TextView text;
        final View meta;
        final View likeIcon;
        final TextView likes;
        final TextView replies;

        Holder(View view) {
            super(view);
            avatar = view.findViewById(R.id.comment_avatar);
            header = view.findViewById(R.id.comment_header);
            text = view.findViewById(R.id.comment_text);
            meta = view.findViewById(R.id.comment_meta);
            likeIcon = view.findViewById(R.id.comment_like_icon);
            likes = view.findViewById(R.id.comment_likes);
            replies = view.findViewById(R.id.comment_replies);
        }
    }
}
