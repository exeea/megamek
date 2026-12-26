/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */

package megamek.client.ui.dialogs;

import java.awt.Component;
import java.io.File;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.filechooser.FileNameExtensionFilter;

import jakarta.annotation.Nullable;
import megamek.client.lobby.LobbyFiles;
import megamek.client.ui.Messages;

/** MUL chooser for MegaMekLab and the Swing client dialogs. */
public class MULSaveDialog extends JFileChooser {
    private final JCheckBox include = new JCheckBox(Messages.getString("ClientGUI.saveUnitListFileDialog.embedUnits"),
          LobbyFiles.MulSave.EMBED_BY_DEFAULT);

    public MULSaveDialog(LobbyFiles.Ask ask) {
        super(ask.directory());
        setDialogTitle(ask.title());
        setFileFilter(new FileNameExtensionFilter(ask.filterName(), ask.extensions().toArray(String[]::new)));
        if (ask.name() != null) {
            setSelectedFile(new File(ask.name()));
        }
        include.setToolTipText(Messages.getString("ClientGUI.saveUnitListFileDialog.embedUnits.tooltip"));
        setAccessory(include);
    }

    public @Nullable LobbyFiles.MulSave choose(@Nullable Component parent) {
        if (showSaveDialog(parent) != APPROVE_OPTION || getSelectedFile() == null) {
            return null;
        }
        return new LobbyFiles.MulSave(getSelectedFile(), include.isSelected());
    }
}
