/* 

 Title:			Myster Open Source
 Author:			Andrew Trumper
 Description:	Generic Myster Code
 
 This code is under GPL

 Copyright Andrew Trumper 2000-2001
 */

package com.myster.net.stream.server;

import java.io.IOException;

import com.myster.net.server.ConnectionContext;
import com.myster.net.server.ConnectionSection;

/**
 * This class implements the standard Myster Header for plugins developers and
 * myself.
 *  
 */

public abstract class ServerStreamHandler implements ConnectionSection {

    public Object getSectionObject() {//Usefull for sending event Dispatchers
                                      // and possibly other things!
        return null;//yipe!
    }

    /** Acknowledges and executes one blocking section before resuming outer dispatch. */
    @Override
    public final void doSection(ConnectionContext context) throws IOException {
        context.socket().out.write(1);
        context.socket().out.flush();
        section(context);
    }

    /**
     * over-ride this function to implement your custom Myster protocol section
     * (aka ConnectionSection)
     *  
     */
    public void section(ConnectionContext c) throws IOException {
        //to be completed by sub classes.
    }
}
