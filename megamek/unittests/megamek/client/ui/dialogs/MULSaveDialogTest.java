/* Copyright (C) 2026 The MegaMek Team. SPDX-License-Identifier: GPL-3.0-or-later */
package megamek.client.ui.dialogs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.io.File;
import java.nio.file.Path;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;

import megamek.client.lobby.LobbyFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MULSaveDialogTest {
    @Test
    void includesDesignsByDefaultAndOnlyReturnsApprovedChoices(@TempDir Path folder) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var ask = LobbyFiles.Ask.mul(LobbyFiles.Route.SAVE_UNIT_LIST, folder.toFile(), "Company.mul");
            for (int action : new int[] { JFileChooser.APPROVE_OPTION, JFileChooser.CANCEL_OPTION }) {
                var dialog = new MULSaveDialog(ask) {
                    @Override
                    public int showSaveDialog(Component parent) {
                        return action;
                    }
                };
                JCheckBox option = (JCheckBox) dialog.getAccessory();
                assertTrue(option.isSelected());
                assertFalse(option.getText().isBlank());
                assertEquals("Company.mul", dialog.getSelectedFile().getName());
                File target = folder.resolve("New company.mul").toFile();
                dialog.setSelectedFile(folder.resolve("New company").toFile());
                if (action == JFileChooser.APPROVE_OPTION) {
                    assertEquals(new LobbyFiles.MulSave(target, true), dialog.choose(null));
                    option.doClick();
                    assertEquals(new LobbyFiles.MulSave(target, false), dialog.choose(null));
                } else {
                    assertNull(dialog.choose(null));
                }
            }
        });
    }
}
