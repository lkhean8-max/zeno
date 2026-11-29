import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter_v2ray/flutter_v2ray.dart';
import 'package:http/http.dart' as http;

void main() => runApp(const ZenoVpnApp());

class ZenoVpnApp extends StatelessWidget {
  const ZenoVpnApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'ZENO VPN',
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark().copyWith(
        scaffoldBackgroundColor: const Color(0xFF070B19),
        primaryColor: const Color(0xFF00A3FF),
      ),
      home: const MainNavigation(),
    );
  }
}

class MainNavigation extends StatefulWidget {
  const MainNavigation({super.key});

  @override
  State<MainNavigation> createState() => _MainNavigationState();
}

class _MainNavigationState extends State<MainNavigation> {
  int _currentIndex = 0;
  late final FlutterV2ray flutterV2ray;
  V2RayStatus v2rayStatus = V2RayStatus();
  List<dynamic> servers = [];
  Map<String, dynamic>? selectedServer;
  double downloadMbps = 0.0;
  bool isTestingSpeed = false;

  final String subUrl = "https://raw.githubusercontent.com/lkhean8-max/zeno/main/sub.json";

  @override
  void initState() {
    super.initState();
    flutterV2ray = FlutterV2ray(
      onStatusChanged: (status) => setState(() => v2rayStatus = status),
    );
    flutterV2ray.initializeV2Ray();
    fetchRemoteServers();
  }

  Future<void> fetchRemoteServers() async {
    try {
      final response = await http.get(Uri.parse(subUrl));
      if (response.statusCode == 200) {
        final data = jsonDecode(response.body);
        setState(() {
          servers = data['servers'] ?? [];
          if (servers.isNotEmpty && selectedServer == null) {
            selectedServer = servers[0];
          }
        });
      }
    } catch (_) {}
  }

  void toggleConnection() async {
    if (v2rayStatus.state == "CONNECTED") {
      flutterV2ray.stopV2Ray();
    } else if (selectedServer != null) {
      if (await flutterV2ray.requestPermission()) {
        V2RayURL parser = FlutterV2ray.parseFromURL(selectedServer!['config_url']);
        flutterV2ray.startV2Ray(
          remark: selectedServer!['name'],
          config: parser.getFullConfiguration(),
        );
      }
    }
  }

  Future<void> runSpeedTest() async {
    setState(() {
      isTestingSpeed = true;
      downloadMbps = 0.0;
    });
    final stopwatch = Stopwatch()..start();
    try {
      final response = await http.get(Uri.parse("https://speed.cloudflare.com/__down?bytes=10000000"));
      stopwatch.stop();
      double seconds = stopwatch.elapsedMilliseconds / 1000.0;
      double megabits = (response.bodyBytes.length * 8) / 1000000.0;
      setState(() {
        downloadMbps = double.parse((megabits / seconds).toStringAsFixed(1));
        isTestingSpeed = false;
      });
    } catch (_) {
      setState(() => isTestingSpeed = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final pages = [
      _buildHomeScreen(),
      _buildSpeedTestScreen(),
      _buildSettingsScreen(),
    ];

    return Scaffold(
      appBar: AppBar(
        backgroundColor: Colors.transparent,
        elevation: 0,
        title: const Text("ZENO VPN", style: TextStyle(fontWeight: FontWeight.bold, letterSpacing: 1.5, color: Colors.cyanAccent)),
        centerTitle: true,
        actions: [
          IconButton(icon: const Icon(Icons.sync, color: Colors.cyanAccent), onPressed: fetchRemoteServers),
        ],
      ),
      body: pages[_currentIndex],
      bottomNavigationBar: BottomNavigationBar(
        backgroundColor: const Color(0xFF0D142C),
        selectedItemColor: Colors.cyanAccent,
        unselectedItemColor: Colors.grey,
        currentIndex: _currentIndex,
        onTap: (index) => setState(() => _currentIndex = index),
        items: const [
          BottomNavigationBarItem(icon: Icon(Icons.shield), label: "Home"),
          BottomNavigationBarItem(icon: Icon(Icons.speed), label: "Speed Test"),
          BottomNavigationBarItem(icon: Icon(Icons.settings), label: "Settings"),
        ],
      ),
    );
  }

  Widget _buildHomeScreen() {
    bool isConnected = v2rayStatus.state == "CONNECTED";
    return Padding(
      padding: const EdgeInsets.all(20),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.spaceBetween,
        children: [
          Column(
            children: [
              const SizedBox(height: 15),
              GestureDetector(
                onTap: toggleConnection,
                child: Container(
                  width: 165,
                  height: 165,
                  decoration: BoxDecoration(
                    shape: BoxShape.circle,
                    gradient: LinearGradient(
                      colors: isConnected
                          ? [Colors.greenAccent, Colors.teal]
                          : [const Color(0xFF0072FF), const Color(0xFF8E2DE2)],
                    ),
                    boxShadow: [
                      BoxShadow(
                        color: (isConnected ? Colors.greenAccent : Colors.blueAccent).withOpacity(0.5),
                        blurRadius: 30,
                        spreadRadius: 5,
                      )
                    ],
                  ),
                  child: const Icon(Icons.power_settings_new, size: 70, color: Colors.white),
                ),
              ),
              const SizedBox(height: 18),
              Text(isConnected ? "Connected" : "Tap to Connect", style: const TextStyle(fontSize: 20, fontWeight: FontWeight.bold)),
              Text(isConnected ? "Secured & Encrypted" : "Disconnected", style: TextStyle(color: isConnected ? Colors.greenAccent : Colors.redAccent)),
            ],
          ),
          Container(
            decoration: BoxDecoration(
              color: const Color(0xFF111936),
              borderRadius: BorderRadius.circular(15),
              border: Border.all(color: Colors.blueAccent.withOpacity(0.4)),
            ),
            child: ListTile(
              leading: const Icon(Icons.public, color: Colors.cyanAccent, size: 32),
              title: Text(selectedServer?['name'] ?? "ជ្រើសរើស Server"),
              subtitle: Text("${selectedServer?['location'] ?? ''} • ${selectedServer?['protocol'] ?? ''}"),
              trailing: const Icon(Icons.arrow_forward_ios, size: 16),
              onTap: _showServerList,
            ),
          ),
          Row(
            mainAxisAlignment: MainAxisAlignment.spaceAround,
            children: [
              _statBox("Download", v2rayStatus.downloadSpeed),
              _statBox("Upload", v2rayStatus.uploadSpeed),
              _statBox("Duration", v2rayStatus.duration),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildSpeedTestScreen() {
    return Center(
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Text("$downloadMbps", style: const TextStyle(fontSize: 56, fontWeight: FontWeight.bold, color: Colors.cyanAccent)),
          const Text("Mbps", style: TextStyle(fontSize: 18, color: Colors.grey)),
          const SizedBox(height: 30),
          ElevatedButton.icon(
            style: ElevatedButton.styleFrom(
              backgroundColor: const Color(0xFF0072FF),
              padding: const EdgeInsets.symmetric(horizontal: 32, vertical: 14),
            ),
            onPressed: isTestingSpeed ? null : runSpeedTest,
            icon: const Icon(Icons.play_arrow),
            label: Text(isTestingSpeed ? "កំពុងវាស់ល្បឿន..." : "Start Test"),
          )
        ],
      ),
    );
  }

  Widget _buildSettingsScreen() {
    return ListView(
      padding: const EdgeInsets.all(16),
      children: const [
        ListTile(leading: Icon(Icons.dns, color: Colors.cyanAccent), title: Text("DNS"), trailing: Text("Cloudflare (1.1.1.1)")),
        ListTile(leading: Icon(Icons.alt_route, color: Colors.cyanAccent), title: Text("Proxy Mode"), trailing: Text("Global")),
        ListTile(leading: Icon(Icons.info_outline, color: Colors.cyanAccent), title: Text("Version"), trailing: Text("ZENO VPN v1.0.0")),
      ],
    );
  }

  Widget _statBox(String label, String value) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
      decoration: BoxDecoration(color: const Color(0xFF111936), borderRadius: BorderRadius.circular(12)),
      child: Column(
        children: [
          Text(value, style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 13)),
          const SizedBox(height: 4),
          Text(label, style: const TextStyle(color: Colors.grey, fontSize: 11)),
        ],
      ),
    );
  }

  void _showServerList() {
    showModalBottomSheet(
      context: context,
      backgroundColor: const Color(0xFF0D142C),
      builder: (context) => ListView.builder(
        itemCount: servers.length,
        itemBuilder: (context, index) {
          final srv = servers[index];
          return ListTile(
            leading: const Icon(Icons.dns, color: Colors.blueAccent),
            title: Text(srv['name']),
            subtitle: Text("${srv['location']} (${srv['protocol']})"),
            trailing: Text("${srv['ping']} ms", style: const TextStyle(color: Colors.greenAccent)),
            onTap: () {
              setState(() => selectedServer = srv);
              Navigator.pop(context);
            },
          );
        },
      ),
    );
  }
}
