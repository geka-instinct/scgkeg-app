package com.geka.scgkeg;

interface IShellService {
    // Runs a shell command as the Shizuku shell uid (2000) and returns
    // combined stdout+stderr followed by "\n[exit=N]".
    String exec(String command);
    int getUid();
    void destroy();
}
