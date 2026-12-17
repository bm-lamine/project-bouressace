package project.dev.common;

import java.rmi.Remote;
import java.rmi.RemoteException;
import project.dev.common.StatusUpdate;

public interface ClientCallback extends Remote {
    void onStatusUpdate(StatusUpdate update) throws RemoteException;
}
