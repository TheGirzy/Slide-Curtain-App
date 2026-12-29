package nl.slide.local;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.ext.SdkExtensions;
import android.util.Log;
import chip.platform.NsdManagerServiceResolver;
import java.net.Inet6Address;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class MatterWifiDiscovery extends NsdManagerServiceResolver {
    private static final String TAG = "SlideMatterDiscovery";
    private static final String COMMISSIONABLE = "_matterc._udp";
    private static final String OPERATIONAL = "_matter._tcp";

    private final ConnectivityManager connectivity;
    private final NsdManager nsd;
    private final Map<String, Advertisement> advertisements = new HashMap<>();
    private Network boundWifi;
    private Network previousBinding;
    private volatile String commissioningStatus = "Waiting for Wi-Fi advertisement";
    private volatile String setupIdentity;

    public MatterWifiDiscovery(Context context) {
        super(context);
        connectivity = context.getSystemService(ConnectivityManager.class);
        nsd = context.getSystemService(NsdManager.class);
    }

    synchronized boolean bindToWifi() {
        Network wifi = wifiNetwork();
        if (wifi == null) return false;
        previousBinding = connectivity.getBoundNetworkForProcess();
        if (!connectivity.bindProcessToNetwork(wifi)) return false;
        boundWifi = wifi;
        return true;
    }

    synchronized void restoreNetworkBinding() {
        advertisements.values().forEach(this::unregister);
        advertisements.clear();
        setupIdentity = null;
        if (boundWifi == null) return;
        if (boundWifi.equals(connectivity.getBoundNetworkForProcess())) {
            connectivity.bindProcessToNetwork(previousBinding);
        }
        boundWifi = null;
        previousBinding = null;
    }

    String getCommissioningStatus() {
        return commissioningStatus;
    }

    String getSetupIdentity() {
        return setupIdentity;
    }

    boolean supportsScopedAdvertisements() {
        return Build.VERSION.SDK_INT >= 35
                || SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU) >= 12;
    }

    @Override
    public synchronized void publish(String name, String host, String type, int port,
            String[] keys, byte[][] values, String[] subtypes) {
        if (!supportsScopedAdvertisements() || !(COMMISSIONABLE.equals(type) || OPERATIONAL.equals(type))) {
            super.publish(name, host, type, port, keys, values, subtypes);
            return;
        }

        Network wifi = boundWifi != null ? boundWifi : wifiNetwork();
        if (wifi == null) {
            Log.w(TAG, "No Wi-Fi network for " + type);
            return;
        }
        var attributes = new LinkedHashMap<String, String>();
        if (keys != null && values != null && keys.length == values.length) {
            for (int i = 0; i < keys.length; i++) {
                if (values[i] != null) attributes.put(keys[i], new String(values[i], StandardCharsets.UTF_8));
            }
        }
        var filters = new LinkedHashSet<String>();
        if (subtypes != null) filters.addAll(Arrays.asList(subtypes));
        if (COMMISSIONABLE.equals(type)) addCommissioningFilters(attributes, filters);

        String identity = type + ':' + name;
        Advertisement current = advertisements.get(identity);
        if (current != null) {
            if (current.matches(wifi, port, attributes, filters)) {
                current.pendingRemoval = false;
                return;
            }
            unregister(current);
        }

        Advertisement advertisement = new Advertisement(identity, wifi, port, attributes, filters);
        try {
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceType(type);
            info.setServiceName(name);
            info.setPort(port);
            info.setNetwork(wifi);
            info.setSubtypes(filters);
            attributes.forEach(info::setAttribute);
            advertisements.put(identity, advertisement);
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, advertisement);
            LinkProperties link = connectivity.getLinkProperties(wifi);
            boolean ipv6 = link != null && link.getLinkAddresses().stream()
                    .anyMatch(address -> address.getAddress() instanceof Inet6Address);
            if (COMMISSIONABLE.equals(type) && !ipv6) commissioningStatus = "Wi-Fi has no IPv6 address";
            Log.i(TAG, "Publishing " + type + " over Wi-Fi on port " + port
                    + " with IPv6 " + (ipv6 ? "available" : "missing"));
        } catch (RuntimeException error) {
            advertisements.remove(identity, advertisement);
            if (COMMISSIONABLE.equals(type)) commissioningStatus = "Android could not advertise the Matter device";
            Log.e(TAG, "Could not publish " + type, error);
        }
    }

    private static void addCommissioningFilters(Map<String, String> attributes, Set<String> filters) {
        String discriminator = attributes.get("D");
        if (discriminator != null) {
            int value = Integer.parseInt(discriminator);
            filters.add("_S" + (value >> 8));
            filters.add("_L" + value);
        }
        if ("1".equals(attributes.get("CM")) || "2".equals(attributes.get("CM"))) filters.add("_CM");
    }

    private Network wifiNetwork() {
        Network active = connectivity.getActiveNetwork();
        if (isWifi(active)) return active;
        for (Network candidate : connectivity.getAllNetworks()) {
            if (isWifi(candidate)) return candidate;
        }
        return null;
    }

    private boolean isWifi(Network network) {
        NetworkCapabilities capabilities = network == null ? null : connectivity.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
    }

    @Override
    public synchronized void removeServices() {
        super.removeServices();
        advertisements.values().forEach(advertisement -> advertisement.pendingRemoval = true);
    }

    @Override
    public synchronized void finalizeServiceUpdate() {
        super.finalizeServiceUpdate();
        var iterator = advertisements.values().iterator();
        while (iterator.hasNext()) {
            Advertisement advertisement = iterator.next();
            if (advertisement.pendingRemoval) {
                iterator.remove();
                if (advertisement.identity.startsWith(COMMISSIONABLE + ':')) setupIdentity = null;
                unregister(advertisement);
            }
        }
    }

    private void unregister(Advertisement advertisement) {
        try {
            nsd.unregisterService(advertisement);
        } catch (IllegalArgumentException error) {
            Log.d(TAG, "Advertisement already unregistered", error);
        }
    }

    private final class Advertisement implements NsdManager.RegistrationListener {
        private final String identity;
        private final Network network;
        private final int port;
        private final Map<String, String> attributes;
        private final Set<String> filters;
        private boolean pendingRemoval;

        private Advertisement(String identity, Network network, int port,
                Map<String, String> attributes, Set<String> filters) {
            this.identity = identity;
            this.network = network;
            this.port = port;
            this.attributes = attributes;
            this.filters = filters;
        }

        private boolean matches(Network network, int port, Map<String, String> attributes, Set<String> filters) {
            return Objects.equals(this.network, network) && this.port == port
                    && this.attributes.equals(attributes) && this.filters.equals(filters);
        }

        @Override public void onServiceRegistered(NsdServiceInfo info) {
            synchronized (MatterWifiDiscovery.this) {
                if (advertisements.get(identity) != this) return;
                if (identity.startsWith(COMMISSIONABLE + ':')) {
                    setupIdentity = attributes.get("VP") + ":" + attributes.get("D");
                    if (!commissioningStatus.equals("Wi-Fi has no IPv6 address")) {
                        commissioningStatus = "Ready to pair on Wi-Fi";
                    }
                    Log.i(TAG, "Commissionable device " + setupIdentity + ", port " + port);
                }
            }
            Log.i(TAG, "Registered " + info.getServiceType() + " on Wi-Fi");
        }

        @Override public void onRegistrationFailed(NsdServiceInfo info, int error) {
            synchronized (MatterWifiDiscovery.this) {
                advertisements.remove(identity, this);
            }
            if (identity.startsWith(COMMISSIONABLE + ':')) commissioningStatus = "Matter advertisement failed (" + error + ")";
            Log.w(TAG, "Registration failed for " + info.getServiceType() + " with code " + error);
        }

        @Override public void onServiceUnregistered(NsdServiceInfo info) {
            Log.i(TAG, "Unregistered " + info.getServiceType());
        }

        @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {
            Log.w(TAG, "Unregistration failed for " + info.getServiceType() + " with code " + error);
        }
    }
}
