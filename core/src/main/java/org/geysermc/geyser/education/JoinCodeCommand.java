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
import org.geysermc.geyser.command.GeyserCommandSource;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;

import static org.incendo.cloud.parser.standard.IntegerParser.integerParser;

/** {@code /edu joincode}: the join codes and the connection ID. */
final class JoinCodeCommand extends EducationCommand {

    private static final String FEATURE = "Join codes";
    private static final String NUMBER = "number";

    JoinCodeCommand(GeyserImpl geyser) {
        super(geyser, "joincode", "Manage Education Edition join codes", "edugeyser.command.joincode");
    }

    @Override
    public void register(CommandManager<GeyserCommandSource> manager) {
        manager.command(baseBuilder(manager).handler(this::execute));
        manager.command(baseBuilder(manager).literal("add")
            .handler(context -> run(context, EducationServices::joinCodes, FEATURE, JoinCodeManager::addAccount)));
        manager.command(baseBuilder(manager).literal("remove").required(NUMBER, integerParser(1))
            .handler(context -> run(context, EducationServices::joinCodes, FEATURE,
                (joinCodes, source) -> joinCodes.removeAccount(source, context.<Integer>get(NUMBER)))));
        manager.command(baseBuilder(manager).literal("rebuild")
            .handler(context -> run(context, EducationServices::joinCodes, FEATURE, JoinCodeManager::forceRebuild)));
    }

    /** Shows the connection ID and every join code. */
    @Override
    public void execute(CommandContext<GeyserCommandSource> context) {
        run(context, EducationServices::joinCodes, FEATURE, JoinCodeManager::showStatus);
    }
}
