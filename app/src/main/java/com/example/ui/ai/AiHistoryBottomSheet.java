package com.example.ui.ai;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.ai.AiChatHistoryRepository;
import com.example.data.local.AiChatSessionEntity;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Material 3 Bottom Sheet displaying saved Meghdoot AI Agent conversations.
 */
final class AiHistoryBottomSheet {

    interface Listener {
        void onSessionSelected(long sessionId);
        void onNewChatRequested();
        void onSessionDeleted(long sessionId);
        void onAllCleared();
    }

    private AiHistoryBottomSheet() {}

    static void show(@NonNull Context context,
                     @NonNull AiChatHistoryRepository repo,
                     long activeSessionId,
                     boolean isBn,
                     @NonNull Listener listener) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        View sheetView = LayoutInflater.from(context).inflate(R.layout.bottom_sheet_ai_history, null);
        dialog.setContentView(sheetView);

        View emptyLayout = sheetView.findViewById(R.id.layout_history_empty);
        RecyclerView rv = sheetView.findViewById(R.id.rv_chat_history);
        MaterialButton btnNewChat = sheetView.findViewById(R.id.btn_history_new_chat);
        MaterialButton btnClearAll = sheetView.findViewById(R.id.btn_clear_all_history);

        List<AiChatSessionEntity> items = new ArrayList<>();
        SessionAdapter adapter = new SessionAdapter(context, items, activeSessionId, isBn,
                session -> {
                    dialog.dismiss();
                    listener.onSessionSelected(session.id);
                },
                session -> repo.deleteSession(session.id, () -> {
                    items.remove(session);
                    if (rv.getAdapter() != null) {
                        rv.getAdapter().notifyDataSetChanged();
                    }
                    updateEmptyState(items, emptyLayout, rv, btnClearAll);
                    listener.onSessionDeleted(session.id);
                })
        );

        rv.setLayoutManager(new LinearLayoutManager(context));
        rv.setAdapter(adapter);

        btnNewChat.setOnClickListener(v -> {
            dialog.dismiss();
            listener.onNewChatRequested();
        });

        btnClearAll.setOnClickListener(v -> new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.ai_history_clear_confirm_title)
                .setMessage(R.string.ai_history_clear_confirm_msg)
                .setPositiveButton(R.string.ai_history_clear_all, (d, which) -> repo.clearAllSessions(() -> {
                    items.clear();
                    adapter.notifyDataSetChanged();
                    updateEmptyState(items, emptyLayout, rv, btnClearAll);
                    listener.onAllCleared();
                    dialog.dismiss();
                }))
                .setNegativeButton(android.R.string.cancel, null)
                .show());

        repo.loadAllSessions(loaded -> {
            items.clear();
            items.addAll(loaded);
            adapter.notifyDataSetChanged();
            updateEmptyState(items, emptyLayout, rv, btnClearAll);
        });

        repo.syncFromCloudAsync(changed -> {
            if (!changed || !dialog.isShowing()) return;
            repo.loadAllSessions(loaded -> {
                if (!dialog.isShowing()) return;
                items.clear();
                items.addAll(loaded);
                adapter.notifyDataSetChanged();
                updateEmptyState(items, emptyLayout, rv, btnClearAll);
            });
        });

        dialog.show();
    }

    private static void updateEmptyState(List<AiChatSessionEntity> items,
                                         View emptyLayout,
                                         RecyclerView rv,
                                         MaterialButton btnClearAll) {
        boolean empty = items.isEmpty();
        emptyLayout.setVisibility(empty ? View.VISIBLE : View.GONE);
        rv.setVisibility(empty ? View.GONE : View.VISIBLE);
        btnClearAll.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private interface SessionClick {
        void onClick(AiChatSessionEntity session);
    }

    private static final class SessionAdapter extends RecyclerView.Adapter<SessionAdapter.VH> {
        private final Context context;
        private final List<AiChatSessionEntity> items;
        private final long activeSessionId;
        private final boolean isBn;
        private final SessionClick onSelect;
        private final SessionClick onDelete;
        private final SimpleDateFormat timeFormat;

        SessionAdapter(Context context,
                       List<AiChatSessionEntity> items,
                       long activeSessionId,
                       boolean isBn,
                       SessionClick onSelect,
                       SessionClick onDelete) {
            this.context = context;
            this.items = items;
            this.activeSessionId = activeSessionId;
            this.isBn = isBn;
            this.onSelect = onSelect;
            this.onDelete = onDelete;
            boolean use24h = new com.example.data.prefs.PreferencesManager(context).is24HourFormat();
            this.timeFormat = new SimpleDateFormat(use24h ? "dd MMM, HH:mm" : "dd MMM, hh:mm a",
                    isBn ? new Locale("bn", "BD") : Locale.US);
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_ai_history_session, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            AiChatSessionEntity s = items.get(position);
            boolean isActive = (s.id == activeSessionId && activeSessionId > 0);

            h.tvTitle.setText(s.title != null && !s.title.isEmpty()
                    ? s.title
                    : context.getString(R.string.ai_agent_title));
            h.tvPreview.setText(s.preview != null ? s.preview : "");

            StringBuilder meta = new StringBuilder();
            if (isActive) {
                meta.append("● ").append(context.getString(R.string.ai_history_active_tag)).append(" • ");
            }
            if (s.locationName != null && !s.locationName.isEmpty()) {
                meta.append(s.locationName).append(" • ");
            }
            meta.append(timeFormat.format(new Date(s.updatedAtMillis)));
            if (s.messageCount > 0) {
                meta.append(" • ").append(context.getString(R.string.ai_history_msgs_count, s.messageCount));
            }
            h.tvMeta.setText(meta.toString());

            h.card.setCardBackgroundColor(ContextCompat.getColor(context,
                    isActive ? R.color.md_primary_container : R.color.md_background));
            h.card.setStrokeColor(ContextCompat.getColor(context,
                    isActive ? R.color.md_primary : R.color.md_outline_variant));
            h.card.setStrokeWidth(isActive ? 3 : 2);

            h.card.setOnClickListener(v -> onSelect.onClick(s));
            h.btnDelete.setOnClickListener(v -> onDelete.onClick(s));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final TextView tvTitle, tvPreview, tvMeta;
            final ImageButton btnDelete;

            VH(@NonNull View itemView) {
                super(itemView);
                card = itemView.findViewById(R.id.card_history_session);
                tvTitle = itemView.findViewById(R.id.tv_session_title);
                tvPreview = itemView.findViewById(R.id.tv_session_preview);
                tvMeta = itemView.findViewById(R.id.tv_session_meta);
                btnDelete = itemView.findViewById(R.id.btn_delete_session);
            }
        }
    }
}
