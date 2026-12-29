package de.baumann.browser.view;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

import de.baumann.browser.R;
import de.baumann.browser.password.PasswordEntry;
import de.baumann.browser.password.PasswordVault;

public class AdapterPasswords extends RecyclerView.Adapter<AdapterPasswords.ViewHolder> {

    public interface OnEntryClickListener {
        void onEntryClick(PasswordEntry entry);
    }

    private final List<PasswordEntry> list;
    private final OnEntryClickListener clickListener;

    public AdapterPasswords(List<PasswordEntry> list, OnEntryClickListener clickListener) {
        this.list = list;
        this.clickListener = clickListener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_password, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        PasswordEntry entry = list.get(position);
        String origin = entry.getOrigin() == null ? "" : entry.getOrigin();
        String displaySite = origin.startsWith("https://") ? origin.substring("https://".length()) : origin;
        holder.title.setText(displaySite);

        String username = entry.getUsername();
        if (username == null || username.isEmpty()) {
            username = holder.itemView.getContext().getString(R.string.pw_no_username);
        }
        holder.subtitle.setText(username);

        holder.itemView.findViewById(R.id.icon_start).setContentDescription(
                holder.itemView.getContext().getString(R.string.pw_manager_title));
        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getBindingAdapterPosition();
            if (pos != RecyclerView.NO_POSITION && pos < list.size()) {
                clickListener.onEntryClick(list.get(pos));
            }
        });
    }

    @Override
    public int getItemCount() {
        return list != null ? list.size() : 0;
    }

    public static class ViewHolder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView subtitle;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.titleView);
            subtitle = itemView.findViewById(R.id.dateView);
        }
    }
}
