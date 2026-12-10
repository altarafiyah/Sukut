// SPDX-License-Identifier: GPL-3.0-only
pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls as Controls
import QtQuick.Controls.Basic as Basic
import QtQuick.Layouts
import QtQuick.Shapes
import org.kde.kirigami as Kirigami

Item {
    id: widget

    required property var controller
    readonly property int unit: Kirigami.Units.gridUnit
    readonly property bool automatic: controller.layoutStyle === 0
    readonly property bool buttonOnly: controller.layoutStyle === 1 || (automatic && width < 9 * unit)
    readonly property bool controls: controller.layoutStyle === 3
    readonly property bool expanded: controls || (automatic && width >= 16 * unit && height >= 10 * unit)
    readonly property bool showBackground: expanded && controller.selectedMode === 2
    readonly property bool dark: controller.darkPanel
    readonly property color surface: dark ? "#202329" : "#fbfcff"
    readonly property color ink: dark ? "#f4f6fb" : "#172233"
    readonly property color subtle: dark ? "#b4c2d7" : "#53637b"
    readonly property color outline: dark ? "#3b4555" : "#d7e0ed"
    readonly property color well: dark ? "#2d333f" : "#ebf0f7"
    readonly property color accent: dark ? "#80bfea" : "#17659b"
    readonly property color actionInk: dark ? "#101923" : "#ffffff"
    readonly property color statusColor: controller.errorText !== "" || controller.attention !== ""
        ? (dark ? "#e3c184" : "#805b20")
        : controller.isOn ? (dark ? "#8be0b0" : "#17613c") : subtle
    readonly property string shortStatus: controller.errorText ? i18n("Check Sukut") : controller.statusText

    Layout.minimumWidth: (controls ? 16 : controller.layoutStyle === 2 ? 9 : 3) * unit
    Layout.minimumHeight: (controls ? 10 : 3) * unit
    Layout.preferredWidth: (controls ? 20 : controller.layoutStyle === 1 ? 3 : 12) * unit
    Layout.preferredHeight: (controls ? 10 : 3) * unit

    CompactRepresentation {
        anchors.centerIn: parent
        width: Math.min(widget.width, 3 * widget.unit)
        height: Math.min(widget.height, 3 * widget.unit)
        visible: widget.buttonOnly
        controller: widget.controller
    }

    StatusPill {
        anchors.fill: parent
        visible: !widget.buttonOnly && !widget.expanded
        controller: widget.controller
    }

    Rectangle {
        anchors.centerIn: parent
        anchors.verticalCenterOffset: 2
        visible: card.visible
        width: card.width
        height: card.height
        radius: card.radius
        color: Qt.alpha(widget.ink, widget.dark ? 0.27 : 0.10)
    }

    Rectangle {
        id: card
        anchors.centerIn: parent
        visible: widget.expanded
        width: Math.min(widget.width - 6, 25 * widget.unit)
        height: Math.min(widget.height - 6, (widget.showBackground ? 9.5 : widget.expanded ? 6.5 : 2.78) * widget.unit)
        radius: widget.expanded ? 17 : height / 2
        color: widget.surface
        border.color: widget.outline

        ColumnLayout {
            anchors.fill: parent
            anchors.margins: widget.expanded ? 15 : 7
            anchors.leftMargin: widget.expanded ? 15 : 9
            anchors.rightMargin: anchors.leftMargin
            spacing: widget.expanded ? 10 : 0

            RowLayout {
                Layout.fillWidth: true
                spacing: widget.expanded ? 10 : 7

                CompactRepresentation {
                    controller: widget.controller
                    Layout.preferredWidth: widget.expanded ? 44 : 34
                    Layout.preferredHeight: Layout.preferredWidth
                    Controls.ToolTip.visible: hovered
                    Controls.ToolTip.delay: 600
                    Controls.ToolTip.text: text
                }

                ColumnLayout {
                    Layout.fillWidth: true
                    spacing: 1

                    Basic.Label {
                        Layout.fillWidth: true
                        text: i18n("Sukut")
                        color: widget.ink
                        font.pixelSize: widget.expanded ? 19 : 14
                        font.weight: Font.DemiBold
                        elide: Text.ElideRight
                    }

                    RowLayout {
                        Layout.fillWidth: true
                        spacing: 5

                        Rectangle {
                            implicitWidth: 6
                            implicitHeight: width
                            radius: width / 2
                            color: widget.statusColor
                        }

                        Basic.Label {
                            Layout.fillWidth: true
                            text: widget.shortStatus
                            color: widget.subtle
                            font.pixelSize: 11
                            elide: Text.ElideRight
                        }
                    }
                }

            }

            RowLayout {
                visible: widget.expanded
                Layout.fillWidth: true
                spacing: 6

                Repeater {
                    model: [i18n("Music Filter"), i18n("Optimized"), i18n("Strict")]
                    Basic.Button {
                        id: modeButton

                        required property int index
                        required property string modelData
                        readonly property color modeColor: (widget.dark
                            ? ["#aaa5ff", "#e7c48e", "#f2a7ab"]
                            : ["#5b52c7", "#795315", "#a02c3b"])[index]

                        Layout.fillWidth: true
                        Layout.preferredWidth: 1
                        Layout.minimumWidth: 0
                        Layout.preferredHeight: 33
                        horizontalPadding: 5
                        hoverEnabled: true
                        text: modelData
                        checkable: true
                        autoExclusive: true
                        checked: widget.controller.selectedMode === index + 1
                        enabled: widget.controller.canAdjust
                        Controls.ToolTip.visible: widget.expanded && hovered && caption.truncated
                        Controls.ToolTip.delay: 600
                        Controls.ToolTip.text: text
                        onClicked: widget.controller.run("mode", index + 1)

                        background: Rectangle {
                            radius: 8
                            color: modeButton.checked ? Qt.tint(widget.surface, Qt.alpha(modeButton.modeColor, 0.15))
                                : (modeButton.hovered ? widget.well : widget.surface)
                            border.width: modeButton.visualFocus ? 2 : 1
                            border.color: modeButton.checked || modeButton.visualFocus ? modeButton.modeColor : widget.outline
                        }

                        contentItem: Basic.Label {
                            id: caption
                            text: modeButton.text
                            color: modeButton.checked ? modeButton.modeColor : widget.ink
                            opacity: modeButton.enabled ? 1 : 0.62
                            font.pixelSize: 11
                            font.weight: Font.DemiBold
                            horizontalAlignment: Text.AlignHCenter
                            verticalAlignment: Text.AlignVCenter
                            elide: Text.ElideRight
                        }
                    }
                }
            }

            ColumnLayout {
                visible: widget.showBackground
                Layout.fillWidth: true
                spacing: 3

                RowLayout {
                    Layout.fillWidth: true

                    Basic.Label {
                        Layout.fillWidth: true
                        text: i18n("Background level")
                        color: widget.subtle
                        font.pixelSize: 11
                    }

                    Basic.Label {
                        text: backgroundLevel.value > 0 ? i18n("+%1 dB", Math.round(backgroundLevel.value))
                            : i18n("%1 dB", Math.round(backgroundLevel.value))
                        color: widget.ink
                        font.pixelSize: 11
                        font.weight: Font.DemiBold
                    }
                }

                Basic.Label {
                    visible: widget.controller.hostReady && !widget.controller.liveBackground
                    Layout.fillWidth: true
                    text: i18n("Update Sukut to adjust background here.")
                    color: widget.subtle
                    font.pixelSize: 11
                    elide: Text.ElideRight
                }

                Basic.Slider {
                    id: backgroundLevel
                    visible: !widget.controller.hostReady || widget.controller.liveBackground

                    property int pendingValue: 0
                    Layout.fillWidth: true
                    Layout.preferredHeight: 22
                    padding: 0
                    from: -20
                    to: 10
                    stepSize: 1
                    snapMode: Basic.Slider.SnapAlways
                    enabled: widget.controller.canAdjust && widget.controller.liveBackground
                    Accessible.name: i18n("Background level")
                    Accessible.description: i18n("Adjusts the background sound in Optimized mode.")
                    onMoved: {
                        pendingValue = Math.round(value);
                        if (!pressed && pendingValue !== widget.controller.backgroundDb)
                            widget.controller.run("background", pendingValue);
                    }
                    onPressedChanged: {
                        if (pressed)
                            pendingValue = Math.round(value);
                        else if (pendingValue !== widget.controller.backgroundDb)
                            widget.controller.run("background", pendingValue);
                    }

                    Binding on value {
                        when: !backgroundLevel.pressed && !widget.controller.working
                        value: widget.controller.backgroundDb
                        restoreMode: Binding.RestoreNone
                    }

                    background: Rectangle {
                        x: 7
                        y: (backgroundLevel.height - height) / 2
                        width: backgroundLevel.width - 14
                        height: 4
                        radius: height / 2
                        color: widget.well

                        Rectangle {
                            width: parent.width * backgroundLevel.position
                            height: parent.height
                            radius: height / 2
                            x: backgroundLevel.mirrored ? parent.width - width : 0
                            color: backgroundLevel.enabled ? widget.accent : widget.subtle
                        }
                    }

                    handle: Rectangle {
                        x: backgroundLevel.visualPosition * (backgroundLevel.width - width)
                        y: (backgroundLevel.height - height) / 2
                        implicitWidth: 14
                        implicitHeight: 14
                        radius: width / 2
                        color: backgroundLevel.enabled ? widget.accent : widget.subtle
                        border.width: backgroundLevel.visualFocus ? 2 : 1
                        border.color: backgroundLevel.visualFocus ? widget.ink : widget.surface
                    }
                }
            }
        }
    }
}
