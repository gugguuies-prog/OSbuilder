// app/src/Main.java
import javax.swing.*;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public class Main {
    private static JCheckBox cbJava, cbSnap, cbFlatpak, cbAppImage, cbXfce, cbPanelBottom;
    private static JTextField wallpaperPath;
    private static JButton chooseWallpaper, generateBtn, runPipelineBtn;
    private static JTextArea log;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(Main::createUI);
    }

    private static void createUI() {
        JFrame f = new JFrame("Générateur d’ISO personnalisée (Debian)");
        f.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        f.setSize(700, 500);
        f.setLocationRelativeTo(null);

        JPanel panel = new JPanel(new BorderLayout(10,10));

        JPanel options = new JPanel(new GridLayout(0,1));
        cbJava = new JCheckBox("Inclure Java (OpenJDK 17)");
        cbSnap = new JCheckBox("Activer Snap (snapd)");
        cbFlatpak = new JCheckBox("Activer Flatpak");
        cbAppImage = new JCheckBox("Support AppImage (libfuse2)");
        cbXfce = new JCheckBox("Environnement XFCE");
        cbPanelBottom = new JCheckBox("Panel XFCE en bas");

        options.add(cbJava);
        options.add(cbSnap);
        options.add(cbFlatpak);
        options.add(cbAppImage);
        options.add(cbXfce);
        options.add(cbPanelBottom);

        JPanel wallpaper = new JPanel(new BorderLayout(5,5));
        wallpaper.add(new JLabel("Fond d’écran (PNG/JPG): "), BorderLayout.WEST);
        wallpaperPath = new JTextField();
        chooseWallpaper = new JButton("Choisir…");
        chooseWallpaper.addActionListener(Main::chooseWallpaper);
        JPanel wpRight = new JPanel(new BorderLayout());
        wpRight.add(chooseWallpaper, BorderLayout.EAST);
        wallpaper.add(wallpaperPath, BorderLayout.CENTER);
        wallpaper.add(wpRight, BorderLayout.SOUTH);

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        generateBtn = new JButton("Générer scripts");
        runPipelineBtn = new JButton("Exécuter pipeline");
        generateBtn.addActionListener(Main::generateScripts);
        runPipelineBtn.addActionListener(Main::runPipeline);
        controls.add(generateBtn);
        controls.add(runPipelineBtn);

        log = new JTextArea();
        log.setEditable(false);
        JScrollPane scroll = new JScrollPane(log);

        JPanel top = new JPanel(new BorderLayout(10,10));
        top.add(options, BorderLayout.NORTH);
        top.add(wallpaper, BorderLayout.SOUTH);

        panel.add(top, BorderLayout.NORTH);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(controls, BorderLayout.SOUTH);

        f.setContentPane(panel);
        f.setVisible(true);
    }

    private static void chooseWallpaper(ActionEvent e) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Choisir un fond d’écran");
        int res = chooser.showOpenDialog(null);
        if (res == JFileChooser.APPROVE_OPTION) {
            wallpaperPath.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private static void generateScripts(ActionEvent e) {
        try {
            Path ws = Paths.get("workspace");
            Files.createDirectories(ws);

            // packages.list.chroot
            List<String> packages = new ArrayList<>();
            packages.add("sudo");
            if (cbJava.isSelected()) packages.add("openjdk-17-jre");
            if (cbSnap.isSelected()) packages.add("snapd");
            if (cbFlatpak.isSelected()) packages.add("flatpak");
            if (cbAppImage.isSelected()) packages.add("libfuse2");
            if (cbXfce.isSelected()) packages.add("xfce4");

            Path configDir = ws.resolve("config");
            Files.createDirectories(configDir);
            Path packagesList = configDir.resolve("packages.list.chroot");
            Files.write(packagesList, String.join("\n", packages).getBytes());

            // Hook de configuration desktop
            Path hooksDir = configDir.resolve("hooks");
            Files.createDirectories(hooksDir);
            Path hook = hooksDir.resolve("10-configure-desktop.chroot");
            StringBuilder hookContent = new StringBuilder();
            hookContent.append("#!/bin/bash\nset -e\n");
            hookContent.append("if command -v xfconf-query >/dev/null 2>&1; then\n");
            if (cbPanelBottom.isSelected()) {
                hookContent.append("  echo 'Positionner panel XFCE en bas…'\n");
                hookContent.append("  xfconf-query --channel xfce4-panel --property /panels/panel-1/position --create --type string --set \"p=10;x=0;y=0\" || true\n");
            }
            hookContent.append("fi\n");
            Files.write(hook, hookContent.toString().getBytes());
            hook.toFile().setExecutable(true);

            // Fond d’écran
            String wp = wallpaperPath.getText().trim();
            if (!wp.isEmpty()) {
                Path dest = ws.resolve("chroot_local-includes/usr/share/backgrounds/custom-wallpaper.png");
                Files.createDirectories(dest.getParent());
                Files.copy(Paths.get(wp), dest, StandardCopyOption.REPLACE_EXISTING);

                // Petit hook pour l’appliquer si XFCE
                Path hookWp = hooksDir.resolve("11-wallpaper-xfce.chroot");
                String wpHook = "#!/bin/bash\nset -e\n" +
                        "if command -v xfconf-query >/dev/null 2>&1; then\n" +
                        "  img=/usr/share/backgrounds/custom-wallpaper.png\n" +
                        "  xfconf-query --channel xfce4-desktop --property /backdrop/single-image --create --type string --set \"$img\" || true\n" +
                        "fi\n";
                Files.write(hookWp, wpHook.getBytes());
                hookWp.toFile().setExecutable(true);
            }

            // build.sh (prépare les fichiers dans workspace)
            Path buildSh = ws.resolve("build.sh");
            String buildScript = "#!/bin/bash\nset -euo pipefail\n" +
                    "echo 'Préparation workspace…'\n" +
                    "ls -l config || true\n" +
                    "ls -l chroot_local-includes || true\n" +
                    "echo 'OK.'\n";
            Files.write(buildSh, buildScript.getBytes());
            buildSh.toFile().setExecutable(true);

            // prepare_env.sh
            Path prep = ws.resolve("prepare_env.sh");
            String prepScript = "#!/bin/bash\nset -euo pipefail\n" +
                    "sudo apt-get update\n" +
                    "sudo apt-get install -y live-build xorriso squashfs-tools debootstrap\n" +
                    "echo 'Environnement prêt.'\n";
            Files.write(prep, prepScript.getBytes());
            prep.toFile().setExecutable(true);

            // make_iso.sh
            Path makeIso = ws.resolve("make_iso.sh");
            String makeScript = "#!/bin/bash\nset -euo pipefail\n" +
                    "ROOT=\"$(cd \"$(dirname \"$0\")\" && pwd)\"\n" +
                    "cd \"$ROOT\"\n" +
                    "bash build.sh\n" +
                    "lb config \\\n" +
                    "  --distribution bookworm \\\n" +
                    "  --linux-flavours amd64 \\\n" +
                    "  --archive-areas \"main contrib non-free non-free-firmware\" \\\n" +
                    "  --binary-images iso-hybrid \\\n" +
                    "  --debian-installer live \\\n" +
                    "  --apt-recommends true\n" +
                    "mkdir -p chroot_local-includes/usr/share/backgrounds\n" +
                    "cp -f chroot_local-includes/usr/share/backgrounds/custom-wallpaper.png chroot_local-includes/usr/share/backgrounds/custom-wallpaper.png || true\n" +
                    "if [ -f config/packages.list.chroot ]; then echo 'Paquets: '; cat config/packages.list.chroot; fi\n" +
                    "sudo lb build\n" +
                    "ISO=$(ls -t *.hybrid.iso *.iso 2>/dev/null | head -n1 || true)\n" +
                    "echo \"ISO générée: ${ISO:-non trouvée}\"\n";
            Files.write(makeIso, makeScript.getBytes());
            makeIso.toFile().setExecutable(true);

            appendLog("Scripts générés dans workspace/. Tu peux lancer prepare_env.sh puis make_iso.sh.");
        } catch (Exception ex) {
            appendLog("Erreur: " + ex.getMessage());
        }
    }

    private static void runPipeline(ActionEvent e) {
        try {
            // Sur Windows, on ne peut pas exécuter bash directement sans WSL; ici on lance un rappel.
            appendLog("Exécution du pipeline: lancez dans un terminal Debian/Ubuntu:");
            appendLog("cd workspace && ./prepare_env.sh && ./make_iso.sh");
        } catch (Exception ex) {
            appendLog("Erreur: " + ex.getMessage());
        }
    }

    private static void appendLog(String s) {
        log.append(s + "\n");
        log.setCaretPosition(log.getDocument().getLength());
    }
}
