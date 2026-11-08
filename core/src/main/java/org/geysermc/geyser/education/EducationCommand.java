/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.education;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.command.GeyserCommand;
import org.geysermc.geyser.command.GeyserCommandSource;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.description.CommandDescription;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * A subcommand of {@code /edu}. Names and permissions match the commands the education extension
 * registered, so existing permission setups keep working.
 */
public abstract sealed class EducationCommand extends GeyserCommand permits JoinCodeCommand, ServerListCommand {

    /** Root permission Geyser generated for the extension's {@code /edu} root command. */
    public static final String ROOT_PERMISSION = "geyser.extension." + EducationServices.COMMAND_ROOT + ".command";
    /** Permission Geyser generated for the extension's {@code /edu help}. */
    public static final String HELP_PERMISSION = "geyser.command.exthelp." + EducationServices.COMMAND_ROOT;

    private final GeyserImpl geyser;

    EducationCommand(GeyserImpl geyser, String name, String description, String permission) {
        // No permission default, like the extension commands
        super(name, description, permission, null);
        this.geyser = geyser;
    }

    public static List<GeyserCommand> all(GeyserImpl geyser) {
        return List.of(new ServerListCommand(geyser), new JoinCodeCommand(geyser));
    }

    @Override
    public String rootCommand() {
        return EducationServices.COMMAND_ROOT;
    }

    @Override
    protected org.incendo.cloud.Command.Builder.Applicable<GeyserCommandSource> meta() {
        // The descriptions are plain English, not locale keys
        return builder -> builder.commandDescription(CommandDescription.commandDescription(description()));
    }

    /**
     * Runs the action on the feature's manager, or tells the sender the feature has not started:
     * the commands exist from the beginning, the managers only once Geyser has started.
     *
     * @param manager finds the manager, which is null until the feature has started
     * @param feature names the feature in the reply, for example "Join codes"
     */
    <M> void run(CommandContext<GeyserCommandSource> context, Function<EducationServices, @Nullable M> manager,
                 String feature, BiConsumer<M, GeyserCommandSource> action) {
        EducationServices services = geyser.getEducationServices();
        M found = services == null ? null : manager.apply(services);
        if (found == null) {
            context.sender().sendMessage(feature + " have not started yet.");
            return;
        }
        action.accept(found, context.sender());
    }
}
