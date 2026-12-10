// SPDX-License-Identifier: GPL-3.0-only
pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Layouts
import QtQuick.Controls as Controls
import org.kde.kirigami as Kirigami
import org.kde.plasma.components as PlasmaComponents

Item {
    id: capsule

    required property var controller
    readonly property bool hasError: controller.errorText !== "" || controller.attention !== ""
    readonly property color indicator: hasError ? Kirigami.Theme.negativeTextColor
        : controller.isOn ? Kirigami.Theme.positiveTextColor : Kirigami.Theme.disabledTextColor

    Layout.minimumWidth: Kirigami.Units.gridUnit * 10
    Layout.preferredWidth: Kirigami.Units.gridUnit * 12
    Layout.minimumHeight: Kirigami.Units.gridUnit * 3
    Layout.preferredHeight: Layout.minimumHeight

    Rectangle {
        width: parent.width
        height: Math.min(parent.height, capsule.Layout.preferredHeight)
        anchors.verticalCenter: parent.verticalCenter
        radius: height / 2
        color: Qt.alpha(Kirigami.Theme.backgroundColor, 0.94)
        border.color: Qt.alpha(Kirigami.Theme.textColor, 0.20)

        RowLayout {
            anchors.fill: parent
            anchors.leftMargin: Kirigami.Units.smallSpacing * 2
            anchors.rightMargin: anchors.leftMargin
            spacing: Kirigami.Units.smallSpacing * 2

            PlasmaComponents.ToolButton {
                Layout.alignment: Qt.AlignVCenter
                Layout.preferredWidth: Kirigami.Units.gridUnit * 2
                Layout.preferredHeight: Layout.preferredWidth
                display: Controls.AbstractButton.IconOnly
                icon.name: "system-shutdown-symbolic"
                icon.color: capsule.indicator
                text: capsule.controller.isOn ? i18n("Stop filtering") : i18n("Start filtering")
                Controls.ToolTip.visible: hovered
                Controls.ToolTip.text: text
                enabled: capsule.controller.canToggle
                onClicked: capsule.controller.toggle()
            }

            Rectangle {
                Layout.preferredWidth: 1
                Layout.preferredHeight: Kirigami.Units.gridUnit
                color: Qt.alpha(Kirigami.Theme.textColor, 0.2)
            }

            ColumnLayout {
                Layout.fillWidth: true
                spacing: 0

                Kirigami.Heading {
                    Layout.fillWidth: true
                    level: 4
                    text: i18n("Sukut")
                    elide: Text.ElideRight
                }

                RowLayout {
                    Layout.fillWidth: true
                    spacing: Kirigami.Units.smallSpacing

                    Rectangle {
                        width: Kirigami.Units.smallSpacing * 1.5
                        height: width
                        radius: width / 2
                        color: capsule.indicator
                    }

                    PlasmaComponents.Label {
                        Layout.fillWidth: true
                        text: capsule.hasError ? i18n("Check Sukut")
                            : capsule.controller.working || !capsule.controller.valid || !capsule.controller.setupComplete
                            ? capsule.controller.statusText
                            : capsule.controller.isOn ? i18n("On") : i18n("Off")
                        elide: Text.ElideRight
                    }
                }
            }
        }
    }
}
