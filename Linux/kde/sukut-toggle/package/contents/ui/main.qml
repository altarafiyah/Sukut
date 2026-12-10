pragma ComponentBehavior: Bound

import QtQuick
import org.kde.kirigami as Kirigami
import org.kde.plasma.core as PlasmaCore
import org.kde.plasma.plasma5support as Plasma5Support
import org.kde.plasma.plasmoid

// SPDX-License-Identifier: GPL-3.0-only
PlasmoidItem {
    id: root

    property int mode: 0
    property int preferredMode: 1
    property int backgroundDb: 0
    property bool liveBackground: false
    property bool hostReady: false
    property bool hostBusy: false
    property bool setupComplete: true
    property bool valid: false
    property string inFlight: ""
    property string requestSource: ""
    property bool statusError: false
    property string errorText: ""
    property string attention: ""
    readonly property bool isOn: mode > 0
    readonly property bool working: hostBusy || (inFlight !== "" && inFlight !== "status")
    readonly property bool canToggle: valid && !working && (isOn || setupComplete)
    readonly property bool canAdjust: hostReady && setupComplete && canToggle
    readonly property int layoutStyle: Plasmoid.configuration.layoutStyle
    readonly property int selectedMode: isOn ? mode : preferredMode
    readonly property color panelColor: Kirigami.Theme.backgroundColor
    readonly property bool darkPanel: panelColor.r * 0.2126 + panelColor.g * 0.7152 + panelColor.b * 0.0722 < 0.5
    readonly property string modeName: mode === 1 ? i18n("Music Filter")
        : mode === 2 ? i18n("Optimized") : mode === 3 ? i18n("Strict") : ""
    readonly property string statusText: working ? i18n("Switching…")
        : !valid ? (errorText ? i18n("Status unavailable") : i18n("Checking…"))
        : !setupComplete ? i18n("Finish setup in Sukut")
        : isOn ? i18n("On · %1", modeName) : i18n("Off")

    readonly property string helperPath: decodeURIComponent(
        Qt.resolvedUrl("../code/sukut_toggle.py").toString().replace(/^file:\/\//, ""))
    readonly property string commandPrefix: "python3 '" + helperPath.replace(/'/g, "'\\''") + "' "

    preferredRepresentation: Plasmoid.formFactor === PlasmaCore.Types.Horizontal
        || Plasmoid.formFactor === PlasmaCore.Types.Vertical ? compactRepresentation : fullRepresentation
    Plasmoid.icon: Qt.resolvedUrl("../icons/sukut.png").toString()
    Plasmoid.status: PlasmaCore.Types.ActiveStatus
    Plasmoid.backgroundHints: Plasmoid.formFactor === PlasmaCore.Types.Planar
        ? PlasmaCore.Types.NoBackground : PlasmaCore.Types.DefaultBackground
    toolTipMainText: i18n("Sukut")
    toolTipSubText: errorText || attention || statusText

    compactRepresentation: CompactRepresentation { controller: root }
    fullRepresentation: FullRepresentation { controller: root }

    function run(action, value) {
        if (inFlight !== "" && inFlight !== "status")
            return;
        if (inFlight === "status") {
            if (action === "status")
                return;
            executor.disconnectSource(requestSource);
        }
        if (action !== "status")
            errorText = "";
        inFlight = action;
        requestSource = commandPrefix + action + (value === undefined ? "" : " " + value);
        executor.connectSource(requestSource);
    }

    function toggle() {
        if (canToggle)
            run(isOn ? "off" : "on");
    }

    function message(code, detail) {
        switch (code) {
        case "not-installed": return i18n("Install Sukut first.");
        case "setup": return i18n("Open Sukut and finish audio setup.");
        case "update": return i18n("Update Sukut to change the background level here.");
        case "optimized-only": return i18n("Choose Optimized to change the background level.");
        case "busy": return i18n("Sukut is switching. Try again in a moment.");
        case "several-hosts": return i18n("More than one Sukut session is active. Open Sukut to check them.");
        case "rejected": return detail || i18n("Sukut could not change filtering.");
        default: return i18n("Could not read Sukut. Open Sukut to check its audio service.");
        }
    }

    Plasma5Support.DataSource {
        id: executor
        engine: "executable"
        connectedSources: []

        onNewData: function(sourceName, data) {
            if (sourceName !== root.requestSource)
                return;
            const action = root.inFlight;
            root.inFlight = "";
            root.requestSource = "";
            disconnectSource(sourceName);
            let result;
            try {
                result = JSON.parse(data.stdout || "{}");
            } catch (_) {
                result = {};
            }
            if (result.ok === true) {
                root.mode = result.mode;
                root.preferredMode = result.preferred || 1;
                root.backgroundDb = result.background || 0;
                root.liveBackground = result.liveBackground === true;
                root.hostReady = result.running;
                root.hostBusy = result.busy;
                root.setupComplete = result.setup;
                root.attention = result.attention || "";
                root.valid = true;
                if (action !== "status" || root.statusError)
                    root.errorText = "";
                root.statusError = false;
                if (action === "open")
                    root.run("status");
            } else {
                root.errorText = root.message(result.error, result.detail);
                root.statusError = action === "status";
                if (root.statusError)
                    root.valid = false;
            }
        }
    }

    Timer {
        interval: root.hostReady ? 2500 : 7000
        repeat: true
        running: true
        onTriggered: root.run("status")
    }

    Component.onCompleted: run("status")
}

