package evernight.client.macro;

import evernight.client.modules.Keybind;

public class SimpleMacro extends Macro {
    public SimpleMacro(String name, Keybind keybind) {
        super(name, MacroType.SIMPLE, keybind);
    }

    @Override
    public void run() {
        for (String command : this.commands) {
            Macro.executeCommands(command);
        }
    }
}