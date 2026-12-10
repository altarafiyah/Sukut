// SPDX-License-Identifier: GPL-3.0-only
import QtQuick.Controls as Controls
import org.kde.kirigami as Kirigami
import org.kde.kcmutils as KCM

KCM.SimpleKCM {
    property alias cfg_layoutStyle: layoutPicker.currentIndex
    property int cfg_layoutStyleDefault: 0

    Kirigami.FormLayout {
        Controls.ComboBox {
            id: layoutPicker
            Kirigami.FormData.label: i18n("Desktop layout")
            implicitContentWidthPolicy: Controls.ComboBox.WidestText
            model: [i18n("Automatic"), i18n("Button only"), i18n("Status pill"), i18n("Full controls")]
        }
    }
}
