// SPDX-License-Identifier: GPL-3.0-only
pragma ComponentBehavior: Bound

import QtQuick
import QtQuick.Controls.Basic as Basic
import org.kde.kirigami as Kirigami

Basic.Button {
    id: button

    required property var controller
    readonly property int markSize: Math.max(12, Math.min(Kirigami.Units.iconSizes.medium,
        Math.min(width, height) - Kirigami.Units.smallSpacing))
    readonly property color accent: controller.darkPanel ? "#80bfea" : "#17659b"

    implicitWidth: Kirigami.Units.iconSizes.medium + Kirigami.Units.largeSpacing
    implicitHeight: implicitWidth
    padding: 0
    hoverEnabled: true
    text: controller.isOn ? i18n("Stop Sukut") : i18n("Start Sukut")
    Accessible.description: controller.errorText || controller.attention || controller.statusText
    enabled: controller.canToggle
    onClicked: controller.toggle()

    background: Rectangle {
        radius: Math.min(width, height) / 4
        color: Qt.alpha(button.accent, button.pressed ? 0.28 : button.hovered ? 0.15 : 0)
        border.width: button.visualFocus ? 2 : 0
        border.color: button.accent
    }

    contentItem: Item {
        Image {
            id: logo
            anchors.centerIn: parent
            width: button.markSize
            height: width
            source: Qt.resolvedUrl("../icons/sukut.png")
            fillMode: Image.PreserveAspectFit
            opacity: button.enabled ? 1 : 0.66
        }

        Rectangle {
            anchors.right: logo.right
            anchors.bottom: logo.bottom
            width: Math.max(6, logo.width * 0.25)
            height: width
            radius: width / 2
            color: button.accent
            border.color: "#101720"
            visible: button.controller.isOn
        }
    }
}
