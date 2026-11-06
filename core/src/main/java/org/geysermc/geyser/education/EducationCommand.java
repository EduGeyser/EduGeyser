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

import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.command.CommandSource;
import org.geysermc.geyser.command.GeyserCommand;
import org.geysermc.geyser.command.GeyserCommandSource;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.description.CommandDescription;

import java.util.List;

import static org.incendo.cloud.parser.standard.StringParser.greedyStringParser;

/**
 * A subcommand of {@code /edu}. Names, permissions, descriptions and argument parsing match
 * the commands the education extension registered, so existing permission setups keep working.
 */
public final class EducationCommand extends GeyserCommand {

    /** Root permission Geyser generated for the extension's {@code /edu} root command. */
    public static final String ROOT_PERMISSION = "geyser.extension." + EducationServices.COMMAND_ROOT + ".command";
    /** Permission Geyser generated for the extension's {@code /edu help}. */
    public static final String HELP_PERMISSION = "geyser.command.exthelp." + EducationServices.COMMAND_ROOT;

    private final GeyserImpl geyser;
    private final Handler handler;

    private EducationCommand(GeyserImpl geyser, String name, String description, String permission, Handler handler) {
        // No permission default, like the extension commands
        super(name, description, permission, null);
        this.geyser = geyser;
        this.handler = handler;
    }

    public static List<GeyserCommand> all(GeyserImpl geyser) {
        return List.of(
            new EducationCommand(geyser, "serverlist", "Manage Education Edition server list registrations",
                "edugeyser.command.serverlist", EducationServices::handleServerListCommand),
            new EducationCommand(geyser, "joincode", "Manage Education Edition join codes",
                "edugeyser.command.joincode", EducationServices::handleJoinCodeCommand)
        );
    }

    @Override
    public String rootCommand() {
        return EducationServices.COMMAND_ROOT;
    }

    @Override
    public void register(CommandManager<GeyserCommandSource> manager) {
        manager.command(baseBuilder(manager)
            .optional("args", greedyStringParser())
            .handler(this::execute));
    }

    @Override
    protected org.incendo.cloud.Command.Builder.Applicable<GeyserCommandSource> meta() {
        // The descriptions are plain English, not locale keys
        return builder -> builder.commandDescription(CommandDescription.commandDescription(description()));
    }

    @Override
    public void execute(CommandContext<GeyserCommandSource> context) {
        // No arguments split into an empty array, which the handlers treat as a status request
        String[] args = context.getOrDefault("args", " ").split(" ");
        EducationServices services = geyser.getEducationServices();
        if (services == null) {
            context.sender().sendMessage("EduGeyser has not finished starting yet.");
            return;
        }
        handler.handle(services, context.sender(), args);
    }

    @FunctionalInterface
    private interface Handler {
        void handle(EducationServices services, CommandSource source, String[] args);
    }
}
