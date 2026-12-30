package de.baumann.browser.browser;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

import de.baumann.browser.database.RecordAction;
import de.baumann.browser.unit.HelperUtils;
import de.baumann.browser.database.RecordUnit;

public class ProfileList {

    private static final List<String> listStandard = new ArrayList<>();
    private static boolean domainsLoaded = false;
    private final Context context;

    public ProfileList(Context context) {
        this.context = context;
        loadDomainsOnce(context);
    }

    private synchronized static void loadDomainsOnce(Context context) {
        if (domainsLoaded) return;
        RecordAction action = new RecordAction(context);
        action.open(false);
        listStandard.clear();
        listStandard.addAll(action.listDomains(RecordUnit.TABLE_STANDARD));
        action.close();
        domainsLoaded = true;
    }

    /**
     * Returns all stored domains that belong to the same website as the given URL/domain.
     * This makes www.example.com, m.example.com and example.com share one site profile.
     */
    public synchronized List<String> findDomains(String url) {
        List<String> matches = new ArrayList<>();
        if (url == null) return matches;
        String siteKey = ProfileConfig.siteKey(url);
        if (siteKey.isEmpty()) return matches;
        for (String domain : listStandard) {
            if (ProfileConfig.siteKey(domain).equals(siteKey)) {
                matches.add(domain);
            }
        }
        return matches;
    }

    public String findDomain(String url) {
        List<String> matches = findDomains(url);
        if (matches.isEmpty()) return null;
        // Prefer an exact host match over a prefix-normalized match.
        String exact = HelperUtils.domain(url);
        for (String domain : matches) {
            if (domain.equals(exact)) return domain;
        }
        return matches.get(0);
    }

    public boolean isWhite(String url) {
        return findDomain(url) != null;
    }

    public synchronized void addDomain(String domain) {
        RecordAction action = new RecordAction(context);
        action.open(true);
        action.addDomain(domain, RecordUnit.TABLE_STANDARD);
        action.close();
        listStandard.add(domain);
    }

    public synchronized void removeDomain(String domain) {
        RecordAction action = new RecordAction(context);
        action.open(true);
        action.deleteDomain(domain, RecordUnit.TABLE_STANDARD);
        action.close();
        listStandard.remove(domain);
    }

    public synchronized void clearDomains() {
        RecordAction action = new RecordAction(context);
        action.open(true);
        // 1. Löscht alle Einträge der Tabelle in der Datenbank
        action.clearTable(RecordUnit.TABLE_STANDARD);
        action.close();

        // 2. Leert die Liste im Arbeitsspeicher
        listStandard.clear();
    }

}
