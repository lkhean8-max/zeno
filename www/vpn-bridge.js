// ZENO VPN - Native Android Xray Bridge
window.AndroidVPN = {
  connect: async function(configUrl) {
    console.log("Connecting to Xray Core with:", configUrl);
    if (window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.V2RayPlugin) {
      try {
        await window.Capacitor.Plugins.V2RayPlugin.startVpn({ url: configUrl });
      } catch (err) {
        alert("VPN Error: " + err.message);
      }
    }
  },
  disconnect: async function() {
    console.log("Disconnecting Xray Core...");
    if (window.Capacitor && window.Capacitor.Plugins && window.Capacitor.Plugins.V2RayPlugin) {
      try {
        await window.Capacitor.Plugins.V2RayPlugin.stopVpn();
      } catch (err) {
        console.error(err);
      }
    }
  }
};
