/*
 * CrimsonFont - replaces the fonts of proxied websites in ZAP.
 *
 * Renico Koen / Crimson Wall / 2026.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.crimsonwall.crimsonfont;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;
import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.model.Model;
import org.zaproxy.zap.utils.I18N;

/**
 * Builds every panel and menu of the add-on without a window. A headless ZAP does not build them,
 * so only this test finds a fault that occurs in the desktop application.
 */
class UiConstructionTest {

    @BeforeAll
    static void registerMessages() {
        Model.getSingleton();
        if (Constant.messages == null) {
            Constant.messages = new I18N(Locale.ENGLISH);
        }
        if (!Constant.messages.containsKey("crimsonfont.desc")) {
            Constant.messages.addMessageBundle(
                    "crimsonfont",
                    ResourceBundle.getBundle(
                            "com.crimsonwall.crimsonfont.resources.Messages",
                            Locale.ENGLISH,
                            UiConstructionTest.class.getClassLoader()));
        }
    }

    // Collects the component, its children, its menu items and its popup menu.
    private static List<Component> tree(Component root, List<Component> out) {
        out.add(root);
        if (root instanceof JMenu menu) {
            for (Component child : menu.getMenuComponents()) {
                tree(child, out);
            }
        } else if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                tree(child, out);
            }
        }
        if (root instanceof JComponent component && component.getComponentPopupMenu() != null) {
            tree(component.getComponentPopupMenu(), out);
        }
        return out;
    }

    // The getters of the hook classes are not public.
    private static List<?> added(Object hookPart, String getter) throws Exception {
        Method method = hookPart.getClass().getDeclaredMethod(getter);
        method.setAccessible(true);
        return (List<?>) method.invoke(hookPart);
    }

    @Test
    void everyPanelAndMenuIsBuiltWithItsText() throws Exception {
        ExtensionCrimsonFont extension = new ExtensionCrimsonFont();
        ExtensionHook hook = new ExtensionHook(Model.getSingleton(), null);
        List<Component> parts = new ArrayList<>();
        List<String> toolsTexts = new ArrayList<>();
        Exception[] failure = new Exception[1];
        SwingUtilities.invokeAndWait(
                () -> {
                    try {
                        extension.hook(hook);
                        extension.addViewComponents(hook);
                        for (Object item : added(hook.getHookMenu(), "getTools")) {
                            toolsTexts.add(((JMenuItem) item).getText());
                            tree((Component) item, parts);
                        }
                        for (Object item : added(hook.getHookMenu(), "getPopupMenus")) {
                            tree((Component) item, parts);
                        }
                        for (Object panel : added(hook.getHookView(), "getWorkPanel")) {
                            tree((Component) panel, parts);
                        }
                        for (Object entry : added(hook.getHookView(), "getOptionsPanel")) {
                            var field = entry.getClass().getDeclaredField("panel");
                            field.setAccessible(true);
                            tree((Component) field.get(entry), parts);
                        }
                        for (Object item : added(hook.getHookView(), "getMainToolBarComponents")) {
                            tree((Component) item, parts);
                        }
                    } catch (Exception e) {
                        failure[0] = e;
                    }
                });
        if (failure[0] != null) {
            throw failure[0];
        }

        // ZAP shows "!key!" for a message key that does not exist.
        for (Component part : parts) {
            String text =
                    part instanceof JLabel label
                            ? label.getText()
                            : part instanceof AbstractButton button ? button.getText() : null;
            assertFalse(text != null && text.matches("!.+!"), text);
        }
        for (String suffix : new String[] {
                    ".menu.toggle", ".menu.presets", ".menu.options", ".menu.diagnostics"
                }) {
            String expected = Constant.messages.getString("crimsonfont" + suffix);
            assertTrue(toolsTexts.contains(expected), suffix + " in " + toolsTexts);
        }
        assertEquals(4, toolsTexts.size());
        // The right-click menu of the message lists.
        assertEquals(1, added(hook.getHookMenu(), "getPopupMenus").size());
    }
}
