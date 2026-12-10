package com.vtinstaller.app;

interface IUserService {
    void destroy() = 16777114;
    void exit() = 16777113;
    String exec(in String[] command) = 1;
}
